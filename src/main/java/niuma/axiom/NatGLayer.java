package niuma.axiom;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.SmoothSettings.require;

/** One instance per tool. All options are display-only, outside the calculation stamp. */
final class NatGLayer implements Layer, LocalUi, SettingsPart {
    enum View {
        OFF("关闭诊断"), MODEL("实际模型"), INDEX("状态索引"), DELTA("修改幅度"),
        CHANGED("仅变化位置"), SKIPPED("仅跳过位置");
        final String title;
        View(String title) { this.title = title; }
    }

    record Display(View view, String key) {
        Fragment fragment() {
            if (view == View.OFF) return Fragment.off(Slot.G);
            var fields = key == null ? Map.of("view", view.name()) : Map.of("view", view.name(), "key", key);
            return new Fragment(Slot.G, VERSION, fields);
        }
        static Display parse(Fragment f) {
            if (f == null) return new Display(View.OFF, null);
            require(f.slot() == Slot.G && f.version() == VERSION, "诊断预览片段归属或版本错误");
            var fields = f.fields();
            if (fields.isEmpty()) return new Display(View.OFF, null);
            require(Set.of("view", "key").containsAll(fields.keySet()), "诊断预览含未知字段");
            String key = fields.get("key");
            require(key == null || !key.isBlank() && key.codePoints().noneMatch(Character::isISOControl),
                "诊断属性或绑定组标识无效");
            for (View view : View.values())
                if (view != View.OFF && view.name().equals(fields.get("view"))) return new Display(view, key);
            throw new IllegalArgumentException("缺少有效的诊断显示方式，关闭时请使用空片段");
        }
    }

    private final Thread owner = Thread.currentThread();
    private Display display = Display.parse(null);
    private List<Key> choices = List.of();
    private NatGIndex index;
    private NatGAxiom overlay;
    private Stamp active;
    private Changes pendingDisplay, presented;
    private List<P> rejected = List.of();

    // Set only by the native selection host. This list belongs to the same frozen read set.
    void skips(List<P> excluded) {
        client();
        if (excluded != rejected) { rejected = Objects.requireNonNull(excluded); index = null; }
    }

    boolean presented(Changes changes) {
        client();
        return changes != null && (nativeModel() || changes == presented);
    }

    private final Function<AxiomWorldRenderContext, NatGAxiom> camera;
    NatGLayer() { this(NatGAxiom::new); }
    NatGLayer(Function<AxiomWorldRenderContext, NatGAxiom> camera) {
        this.camera = Objects.requireNonNull(camera);
    }

    private void client() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("诊断预览需要客户端线程");
    }

    static Key resolve(List<Key> keys, String id) {
        if (id == null) return keys.isEmpty() ? null : keys.getFirst();
        for (Key key : keys) if (key.id().equals(id)) return key;
        return null;
    }

    /** The host provides the complete new plan before atomically accepting a preset. */
    void validateFor(Fragment f, List<Key> plan) {
        client();
        Display next = Display.parse(f);
        require(next.key == null || resolve(plan, next.key) != null, "所选诊断属性或绑定组已失效");
    }

    void choices(List<Key> keys) {
        client();
        choices = List.copyOf(keys);
    }

    public Fragment save() { client(); return display.fragment(); }
    public void validate(Fragment f) { client(); Display.parse(f); }
    public void load(Fragment f) {
        client();
        Display next = Display.parse(f);
        if (next.equals(display)) return;
        if (next.view == View.OFF || !Objects.equals(next.key, display.key)) index = null;
        overlay = null;
        presented = pendingDisplay = null;
        display = next;
    }

    boolean nativeModel() {
        client();
        return display.view == View.OFF || display.view == View.MODEL;
    }

    public void render(Fragment value, Consumer<Fragment> propose, Consumer<String> warn) {
        client();
        try {
            Display current = Display.parse(value);
            NatGAxiom panel = overlay;
            Changes ready = pendingDisplay;
            pendingDisplay = null;
            overlay = null; // consume at most once, even if the editor renders the panel twice
            Display next = NatGAxiom.controls(current, choices);
            if (!next.equals(current)) {
                validateFor(next.fragment(), choices);
                propose.accept(next.fragment());
            } else if (panel != null && current.equals(display)) {
                panel.present();
                presented = ready;
            }
        } catch (IllegalArgumentException invalid) {
            warn.accept(invalid.getMessage());
        }
    }

    public boolean input(Input e) {
        client();
        if (e == null || e.event() == Event.CANCEL || e.event() == Event.CLEAR ||
            e.event() == Event.DESELECT || e.event() == Event.WORLD_CHANGE ||
            active != null && !active.equals(e.stamp())) reset();
        // The host still owns Escape, mouse gestures and all confirmations.
        return false;
    }

    public void reset() { clear(); }
    public void clear() {
        client();
        active = null;
        index = null;
        overlay = null;
        choices = List.of();
        presented = pendingDisplay = null;
        rejected = List.of();
    }

    private boolean bind(Job job, Changes shown) {
        if (job == null || shown == null || !job.original().stamp().equals(shown.stamp())) {
            reset();
            return false;
        }
        if (!shown.stamp().equals(active)) {
            var frozen = rejected;
            clear();
            rejected = frozen;
        }
        active = shown.stamp();
        choices = job.keys();
        return true;
    }

    /** Call in the tool's world pass, after its live permission and revision checks.
     * The host keeps the complete region for submission, even while displaying marks. */
    boolean renderWorld(AxiomWorldRenderContext context, ChunkedBlockRegion region, Stamp live,
                        Job job, Changes shown, Input pointer) {
        client();
        overlay = null;
        if (shown == null || !shown.stamp().equals(live) || !bind(job, shown)) {
            reset();
            return false;
        }
        try {
            if (display.view == View.OFF) {
                NatGAxiom.renderModels(context, region);
                return true;
            }
            P hit = pointer != null && pointer.event() == Event.MOVE && live.equals(pointer.stamp())
                && pointer.overWorld() && !pointer.editing() ? pointer.hit() : null;
            var frame = camera.apply(context);
            project(job, shown, null, hit, frame);
            if (frame.models) NatGAxiom.renderModels(context, region);
            overlay = frame;
            pendingDisplay = shown;
            return true;
        } catch (RuntimeException | Error failure) {
            reset();
            throw failure;
        }
    }

    public void draw(Job job, Changes shown, String key, P hovered, Surface surface) {
        client();
        overlay = null;
        if (!bind(job, shown) || display.view == View.OFF) return;
        try {
            project(job, shown, key, hovered, surface);
        } catch (RuntimeException | Error failure) {
            reset();
            throw failure;
        }
    }

    private void project(Job job, Changes shown, String override, P hovered, Surface surface) {
        View view = display.view;
        if (view == View.MODEL) {
            if (surface instanceof NatGAxiom nativeFrame) nativeFrame.models = true;
            else models(job, shown, surface);
        }
        Key key = resolve(job.keys(), override == null ? display.key : override);
        if (key == null) {
            index = null;
            surface.text("诊断属性或绑定组不可用，请重新选择");
            summary(shown, surface);
            return;
        }
        if (index == null || index.job != job || index.shown != shown || index.key != key)
            index = new NatGIndex(job, shown, key, rejected);
        surface.text(view.title + " · " + NatGDetail.shortText(key.id()));
        if (shown.points().isEmpty()) surface.text("无逐点诊断，缺失信息不可用");
        index.draw(view, hovered, surface);
        if (view != View.MODEL) {
            if (view == View.INDEX) surface.text("# 最终索引从 0 开始，紫蓝到薄荷绿表示从首行到末行");
            else surface.text("数字为索引差，颜色越亮表示幅度越大");
            surface.text(key.ring() ? "循环列表按最短环距，+ 沿列表，- 逆列表，± 正反等距" :
                "按列表索引升降，倒序时实际层数可能相反");
            if (surface instanceof NatGAxiom nativeFrame) nativeFrame.legend = view;
            else {
                surface.text("图例  + 增加  - 降低  0 不变  ! 无效候选  E 实体保护  × 蒙版排除");
                surface.text("R 只读边缘  / 其他跳过  ? 不可用");
            }
        }
        summary(shown, surface);
    }

    private static void summary(Changes shown, Surface surface) {
        surface.text("全部键共修改 " + shown.changed().size() + " 处 · 诊断 " + shown.points().size() + " 条");
        if (shown.counts().getOrDefault("truncated",0L)>0 || shown.counts().getOrDefault("H_DETAIL_LIMIT",0L)>0)
            surface.text("已达明细上限，汇总与实际变更完整。未保留的数值显示为不可用。");
        int used = 0;
        for (var entry : shown.counts().entrySet()) {
            if (used++ == 12) {
                surface.text("另有 " + (shown.counts().size() - 12) + " 项汇总未展开");
                break;
            }
            surface.text(NatGDetail.explain(entry.getKey()) + "  " + entry.getValue());
        }
    }

    private static void models(Job job, Changes shown, Surface surface) {
        int n = 0;
        for (var entry : shown.changed().entrySet()) {
            P p = entry.getKey();
            Site site = job.original().at(p);
            boolean terrain=shown.counts().containsKey("ADDED")||shown.counts().containsKey("REMOVED");
            if(!surface.visible(p)||!terrain&&(!site.writable()||!site.state().block().equals(entry.getValue().block())))continue;
            if (n++ == NatGIndex.MAX_MARKS) {
                surface.text("已达模型显示上限，仅截断显示");
                break;
            }
            surface.model(p, entry.getValue());
        }
    }
}
