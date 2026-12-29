package niuma.axiom;

import java.util.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatGLayer.View;

/** Only display facts. In particular no value-to-index inversion for duplicate rows. */
final class NatGDetail {
    static final String NA = "不可用";
    enum Kind {
        ADD("+块","增加方块",0xff54f1ba), REMOVE("-块","减少方块",0xffff745e),
        UP("+", "索引增加", 0xffff9c3d), DOWN("-", "索引降低", 0xff48aaff),
        SAME("0", "索引不变", 0xffc4cdd6), TIE("±", "环上等距", 0xffffdf82),
        INVALID("!", "无效候选", 0xffff5375), DATA("E", "实体或数据保护", 0xffd487ff),
        MASK("×", "蒙版或选区排除", 0xffffd137), EDGE("R", "只读边缘", 0xff52dec6),
        SKIP("/", "其他跳过", 0xffacbf86), UNKNOWN("?", NA, 0xff8997a7);
        final String sign, label;
        final int argb;
        Kind(String sign, String label, int argb) {
            this.sign = sign;
            this.label = label;
            this.argb = argb;
        }
    }

    final Key key;
    final P pos;
    final State before, after;
    final Diagnostic diagnostic;
    final String reason;
    final boolean changed, skipped;
    final Integer from, to;
    final int delta;
    final Kind kind;

    NatGDetail(Key key, P pos, Site site, Changes shown, Diagnostic d) {
        this.key = key;
        this.pos = pos;
        diagnostic = d;
        var actual=shown.changed().get(pos);
        boolean add=actual!=null&&shown.counts().containsKey("ADDED")&&(site.air()||site.state()==null&&!site.valid());
        boolean remove=NatVertical.AIR.equals(actual)&&shown.counts().containsKey("REMOVED");
        boolean lower=actual!=null&&shown.counts().containsKey("RESMOOTHED")&&!site.target()&&!add;
        before = add?NatVertical.AIR:site.state() != null ? site.state() : d == null ? null : d.before();
        // Never present a proposed intermediate row as the final block.
        State net = site.writable()||add||remove||lower ? actual : null;
        if (net != null && !add&&!remove&&(before==null||!net.block().equals(before.block()))) net = null;
        after = net != null ? net : d != null && Objects.equals(d.after(), before) ? before : null;
        changed = add||remove||net != null && differs(key, before, net);
        reason = add||remove||lower?"":!site.valid() ? site.reason() : !site.target() ? "G_EDGE" :
            d == null ? "" : d.reason();
        skipped = !reason.isEmpty() && !reason.equals("SAME");
        from = index(d == null ? null : d.originalIndex());
        to = index(d == null ? null : d.finalIndex());
        int diff = from == null || to == null ? 0 : to - from;
        int size = key.rows().size();
        if (key.ring() && 2 * Math.abs(diff) > size) diff -= Integer.signum(diff) * size;
        delta = diff;
        if(add)kind=Kind.ADD;else if(remove)kind=Kind.REMOVE;else if (skipped) kind = skipKind(reason);
        else if (from == null || to == null) kind = Kind.UNKNOWN;
        else if (key.ring() && 2 * Math.abs(diff) == size) kind = Kind.TIE;
        else kind = diff == 0 ? Kind.SAME : diff > 0 ? Kind.UP : Kind.DOWN;
    }

    private Integer index(Integer value) {
        return value != null && value >= 0 && value < key.rows().size() ? value : null;
    }

    private static boolean differs(Key key, State a, State b) {
        for (String col : key.columns()) {
            String left = a.values().get(col), right = b.values().get(col);
            if (left != null && right != null && !left.equals(right)) return true;
        }
        return false;
    }

    private static Kind skipKind(String reason) {
        return switch (reason) {
            case "MASK" -> Kind.MASK;
            case "DATA" -> Kind.DATA;
            case "G_EDGE", "B_EDGE", "F_EDGE", "H_READ_ONLY", "D_READ_ONLY" -> Kind.EDGE;
            case "ZERO", "DISABLED", "ILLEGAL", "COMBINATION", "SHAPE", "F_ILLEGAL_ROW",
                 "F_INCOMPATIBLE", "H_NO_ENDPOINT" -> Kind.INVALID;
            default -> Kind.SKIP;
        };
    }

    static String explain(String code) {
        if (code.startsWith("key_")) return "属性 · " + explain(code.substring(4));
        if (code.startsWith("H_KEY_")) return "属性 · " + explain(code.substring(6));
        return switch (code) {
            case "G_EDGE", "B_EDGE", "F_EDGE" -> "只读边缘";
            case "SURFACE" -> "上方非空气或不可读";
            case "ADDED" -> "增加方块";
            case "REMOVED" -> "减少方块";
            case "RESMOOTHED" -> "下层重新平滑";
            case "VERTICAL_BLOCKED" -> "增减位置受保护或已占用";
            case "VERTICAL_CONFLICT" -> "同列或属性冲突";
            case "B_ANCHOR" -> "固定位置锚点";
            case "B_FIXED" -> "固定状态或锚点";
            case "B_EXCLUDED" -> "已排除";
            case "B_DIRECTION" -> "不符合单向限制";
            case "E_BALANCED" -> "循环方向抵消，保留原值";
            case "F_INCOMPATIBLE" -> "绑定列不适用于此方块";
            case "F_ILLEGAL_ROW" -> "绑定组合非法";
            case "F_STALE" -> "绑定规则已失效";
            case "H_NO_KEY" -> "没有可用属性";
            case "H_NO_ENDPOINT" -> "没有有效端值";
            case "H_OUTSIDE" -> "渐变范围以外";
            case "H_RING" -> "渐变不支持循环列表";
            case "H_READ_ONLY", "D_READ_ONLY" -> "只读范围";
            case "AIR", "D_AIR" -> "空气";
            case "scanned", "H_SCANNED" -> "扫描位置";
            case "valid" -> "有效位置";
            case "changed", "H_CHANGED" -> "修改位置";
            case "skipped" -> "跳过位置";
            case "truncated", "H_DETAIL_LIMIT" -> "未展开的诊断明细";
            default -> {
                for (var r : SmoothStroke.Reason.values()) if (r.name().equals(code)) yield r.label;
                yield "原因代码 " + shortText(code);
            }
        };
    }

    boolean show(View view) {
        return switch (view) {
            case CHANGED -> changed;
            case SKIPPED -> skipped;
            case INDEX, DELTA -> diagnostic != null || changed || skipped;
            default -> false;
        };
    }

    private String movement() {
        return switch (kind) {
            case UP, DOWN, TIE -> kind.sign + Math.abs(delta);
            default -> kind.sign;
        };
    }

    void paint(View view, Surface target) {
        String label = movement();
        int color = kind.argb;
        int last = key.rows().size() - 1;
        if (view == View.INDEX && !skipped && to != null) {
            // Encode the final list position independently of direction and of physical height.
            float t = (float) to / Math.max(1, last);
            color = gradient(0xff6874e8, 0xff54f1ba, t);
            label = "#" + to + " " + kind.sign;
        } else if (kind == Kind.UP || kind == Kind.DOWN) {
            float t = (float) Math.sqrt((double) Math.abs(delta) /
                Math.max(1, key.ring() ? key.rows().size() / 2 : last));
            color = gradient(kind == Kind.UP ? 0xffdc7031 : 0xff3988df,
                             kind == Kind.UP ? 0xffffdd87 : 0xff92eaff, t);
        }
        target.mark(pos, color, label);
    }

    private static int gradient(int a, int b, float t) {
        int color = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int x = (a >>> shift) & 255, y = (b >>> shift) & 255;
            color |= Math.round(x + (y - x) * t) << shift;
        }
        return color;
    }

    static String shortText(String s) {
        if (s == null) return NA;
        String part = s.length() > 160 ? s.substring(0, 159) + "…" : s;
        return part.replace('\n',' ').replace('\r',' ').replace('\0',' ');
    }

    private static String value(State state, String col) {
        return state == null ? NA : shortText(state.values().get(col));
    }

    void describe(Surface target) {
        target.text("悬停 (" + pos.x() + ", " + pos.y() + ", " + pos.z() + ")  " +
            (before == null ? NA : shortText(before.block())));
        if(kind==Kind.ADD||kind==Kind.REMOVE)target.text(kind.label+" → "+shortText(after.block()));
        int columns = key.columns().size();
        for (int i = 0; i < Math.min(16, columns); i++) {
            String col = key.columns().get(i);
            target.text(shortText(col) + "  " + value(before,col) + " → " + value(after,col));
        }
        if (columns > 16) target.text("另有 " + (columns-16) + " 列未显示");
        Double t = diagnostic == null ? null : diagnostic.continuous();
        Long n = diagnostic == null ? null : diagnostic.validSamples();
        target.text("原始索引 " + Objects.toString(from, NA) + "  连续目标 " +
            (t != null && Double.isFinite(t) ? t.toString() : NA));
        target.text("最终索引 " + Objects.toString(to, NA) + "  有效样本数 " +
            (n != null && n >= 0 ? n.toString() : NA));
        if (!skipped && from != null && to != null) {
            target.text((key.ring() ? "最短环距 " : "索引差 ") + movement() +
                (kind == Kind.TIE ? "，正反等距，方向未定" : ""));
            if (delta != 0 && key.rows().get(from).values().equals(key.rows().get(to).values()))
                target.text("重复行，索引不同，属性值相同");
        }
        String why = reason.isEmpty() ? (diagnostic == null ? NA : "无") : explain(reason);
        target.text("跳过原因 " + why);
    }
}
