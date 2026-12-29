package niuma.axiom;

import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import net.minecraft.class_243;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector4f;
import java.util.*;
import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatGLayer.*;

/** The world pass snapshots only camera numbers. Draw-list access belongs to the ImGui pass. */
final class NatGAxiom implements Surface {
    record Mark(float x, float y, float depth, int color, String symbol) {}
    private final double x, y, z;
    private final Matrix4f transform;
    private final Vector4f clip = new Vector4f();
    final List<Mark> marks = new ArrayList<>();
    final List<String> lines = new ArrayList<>();
    boolean models;
    View legend;

    NatGAxiom(AxiomWorldRenderContext ctx) {
        this(ctx.x(), ctx.y(), ctx.z(), ctx.rotation(), ctx.projection());
    }

    NatGAxiom(double x, double y, double z, Quaternionfc rotation, Matrix4fc projection) {
        this.x = x;
        this.y = y;
        this.z = z;
        transform = new Matrix4f(projection).rotate(new Quaternionf(rotation).conjugate());
    }

    static void renderModels(AxiomWorldRenderContext context, ChunkedBlockRegion region) {
        if (region.count() > 0) region.render(context, class_243.field_1353, .8f, .18f);
    }

    public boolean visible(P p) {
        clip.set((float) (p.x() + .5 - x), (float) (p.y() + .5 - y),
                 (float) (p.z() + .5 - z), 1).mul(transform);
        return Float.isFinite(clip.w) && clip.w > 0 && Math.abs(clip.x) <= clip.w
            && Math.abs(clip.y) <= clip.w && Math.abs(clip.z) <= clip.w;
    }

    public void mark(P p, int argb, String symbol) {
        if (marks.size() < NatGIndex.MAX_MARKS && visible(p))
            marks.add(new Mark(clip.x / clip.w, clip.y / clip.w, clip.z / clip.w, abgr(argb), symbol));
    }

    // The complete native region is already populated. Batch model requests into a single render.
    public void model(P p, State state) { models = true; }
    public void text(String label) { lines.add(label); }

    static int abgr(int argb) {
        return (argb & 0xff00ff00) | (argb & 255) << 16 | (argb >>> 16 & 255);
    }

    private static void wrap(String s) {
        pushTextWrapPos(0);
        try { textUnformatted(s); }
        finally { popTextWrapPos(); }
    }

    private static String title(Key key, int number) {
        String name = NatGDetail.shortText(key.columns().getFirst()).replace('#','＃');
        return number + " · " + (key.columns().size() == 1 ? name :
            "绑定组 " + NatGDetail.shortText(key.id()).replace('#','＃') + " (" + key.columns().size() + " 列)");
    }

    // Proposals do not mutate the active fragment. Escape closes a combo without applying.
    static Display controls(Display current, List<Key> keys) {
        pushID("niuma_parallel_g_preview");
        try {
            if (checkbox("诊断预览", current.view() != View.OFF))
                return new Display(current.view() == View.OFF ? View.MODEL : View.OFF, null);
            if (current.view() == View.OFF) return current;
            setNextItemWidth(-1);
            if (beginCombo("##view", current.view().title)) {
                try {
                    for (View view : View.values()) {
                        if (view != View.OFF && selectable(view.title, view == current.view()))
                            return new Display(view, current.key());
                    }
                } finally { endCombo(); }
            }
            wrap("属性或绑定组");
            Key selected = resolve(keys, current.key());
            String caption = selected == null ? "不可用" : title(selected, keys.indexOf(selected) + 1);
            setNextItemWidth(-1);
            if (beginCombo("##key", current.key() == null ? "自动 · " + caption : caption)) {
                try {
                    if (selectable("自动选择首项", current.key() == null))
                        return new Display(current.view(), null);
                    for (int i = 0; i < keys.size(); i++) {
                        Key k = keys.get(i);
                        if (selectable(title(k, i + 1) + "###g" + i, k.id().equals(current.key())))
                            return new Display(current.view(), k.id());
                        if (isItemHovered()) setTooltip(NatGDetail.shortText(k.id()));
                    }
                } finally { endCombo(); }
            }
            if (selected != null) wrap(NatGDetail.shortText(selected.id()));
            else wrap("请先选择有效属性或绑定组");
            return current;
        } finally { popID(); }
    }

    void present() {
        if (!marks.isEmpty()) paintViewport();
        for (String line : lines) wrap(line);
        if (legend == null) return;
        wrap("图例");
        for (var kind : NatGDetail.Kind.values()) {
            if (kind == NatGDetail.Kind.TIE) continue;
            if (legend == View.INDEX && (kind == NatGDetail.Kind.UP ||
                    kind == NatGDetail.Kind.DOWN || kind == NatGDetail.Kind.SAME)) {
                wrap(kind.sign + " " + kind.label);
            } else {
                textColored(abgr(kind.argb), kind.sign);
                if (getContentRegionAvailX() > getFontSize() * 4) sameLine();
                wrap(kind.label);
            }
        }
    }

    private void paintViewport() {
        int width = EditorUI.frameWidth, height = EditorUI.frameHeight;
        if (width <= 0 || height <= 0) return;
        float left = getMainViewport().getPosX() + EditorUI.frameX;
        float top = getMainViewport().getPosY() + EditorUI.frameY;
        float font = Math.max(1, getFontSize()), pad = font * .22f;
        // Draw distant labels first. Do not capture input or create an ImGui window.
        marks.sort(Comparator.comparingDouble(Mark::depth).reversed());
        var draw = getForegroundDrawList();
        draw.pushClipRect(left, top, left + width, top + height, true);
        try {
            for (Mark m : marks) {
                float cx = left + width * (1 + m.x) / 2, cy = top + height * (1 - m.y) / 2;
                float textHalf = calcTextSizeX(m.symbol) * .5f;
                float half = Math.max(font * .35f, textHalf);
                float w = half + pad, h = font * .5f + pad;
                draw.addRectFilled(cx-w-1, cy-h-1, cx+w+1, cy+h+1, 0xee181311, pad);
                draw.addRectFilled(cx-w, cy-h, cx+w, cy+h, m.color, pad);
                draw.addText(cx - textHalf, cy - font * .5f, 0xff17120e, m.symbol);
            }
        } finally { draw.popClipRect(); }
    }
}
