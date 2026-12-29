package niuma.axiom;

import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;

/** One instance per tool session. Only the settings frozen in Job affect a run. */
final class NatCIterations implements Iterations, SettingsPart, LocalUi {
    static final int SLIDER_ROUNDS = 20;
    static final long MAX_SLOTS = 2_000_000L;
    private final Thread owner = Thread.currentThread();
    private Fragment saved = Fragment.off(Slot.C);
    private NatCStep active;
    private Fragment editing;
    private int rounds;
    private boolean stable;

    /** Optional host evidence not carried by P1. Preparation was already charged before run. */
    record NatCContext(long preparation, long mappingSlots, long brushVolume,
                       BiPredicate<P, String> mayWrite) {
        NatCContext {
            require(preparation >= 0 && preparation <= SmoothStroke.MAX_WORK, "预处理超出计算预算");
            require(mappingSlots >= 0 && mappingSlots <= MAX_SLOTS, "状态映射超限");
            require(brushVolume >= 0 && brushVolume <= NatLimit.BOX, "笔刷包围盒超限");
            Objects.requireNonNull(mayWrite);
        }
        static NatCContext basic() { return new NatCContext(0, 0, 0, (p, name) -> true); }
    }

    record NatCOptions(int rounds, boolean stable) {
        NatCOptions {
            require(rounds >= 1, "迭代次数必须为正整数");
        }

        static NatCOptions parse(Fragment value) {
            if (value == null) return new NatCOptions(1, false);
            require(value.slot() == Slot.C && value.version() == VERSION, "迭代设置归属或版本错误");
            var fields = value.fields();
            require(fields.size() <= 2, "迭代设置含未知字段");
            for (String key : fields.keySet())
                require(key.equals("rounds") || key.equals("stopWhenStable"), "迭代设置含未知字段");
            String n = fields.getOrDefault("rounds", "1");
            String stop = fields.getOrDefault("stopWhenStable", "false");
            require(n.matches("[1-9][0-9]*"), "迭代次数应为正整数");
            require(stop.equals("true") || stop.equals("false"), "稳定停止选项无效");
            try { return new NatCOptions(Integer.parseInt(n), Boolean.parseBoolean(stop)); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("迭代次数超出计算预算"); }
        }

        Fragment fragment() {
            if (rounds == 1 && !stable) return Fragment.off(Slot.C);
            return new Fragment(Slot.C, VERSION, Map.of("rounds", Integer.toString(rounds),
                    "stopWhenStable", Boolean.toString(stable)));
        }
    }

    void checkThread() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("请在客户端线程操作迭代");
    }

    @Override public Fragment save() { checkThread(); return saved; }
    boolean editing() { return editing != null; }
    @Override public void validate(Fragment draft) { NatCOptions.parse(draft); }
    @Override public void load(Fragment checked) {
        checkThread();
        Fragment next = NatCOptions.parse(checked).fragment();
        reset();
        saved = next;
    }

    @Override public Step<Round> run(Job job, Estimate size, OneRound single, Consumer<Progress> progress) {
        return run(job, size, single, progress, NatCContext.basic());
    }

    Step<Round> run(Job job, Estimate size, OneRound single, Consumer<Progress> progress, NatCContext context) {
        checkThread();
        if (active != null) throw new IllegalStateException("请先关闭上一笔迭代");
        var options = NatCOptions.parse(job.options().get(Slot.C));
        active = new NatCStep(this, job, options, size, single, progress, context);
        return active;
    }

    void released(NatCStep step) { if (active == step) active = null; }

    @Override public void reset() {
        checkThread();
        editing = null;
        if (active != null) active.close();
    }

    @Override public boolean input(Input event) {
        checkThread();
        return switch (event.event()) {
            case CANCEL, CLEAR, DESELECT, WORLD_CHANGE -> {
                boolean handled = editing != null || (active != null && !active.done());
                reset();
                yield handled && event.event() == Event.CANCEL;
            }
            default -> false;
        };
    }

    @Override public void render(Fragment value, Consumer<Fragment> propose, Consumer<String> warn) {
        checkThread();
        pushID("niuma_smooth_c_iterations");
        try {
            if (active != null) {
                textWrapped(active.status());
                if (!active.done() && NatOptionsUi.action("取消计算")) reset();
                return;
            }
            Fragment current = value == null ? Fragment.off(Slot.C) : value;
            if (!current.equals(editing)) {
                NatCOptions opts;
                try { opts = NatCOptions.parse(current); }
                catch (IllegalArgumentException bad) { warn.accept(bad.getMessage()); return; }
                editing = null;
                rounds = opts.rounds();
                stable = opts.stable();
            }
            int[] n = {rounds};
            boolean row=NatOptionsUi.across(16);
            setNextItemWidth(row?-getFontSize()*11:-1);
            if (sliderInt(row?"轮数###rounds":"##rounds", n, 1, SLIDER_ROUNDS)) {
                rounds = Math.max(1, n[0]);
                editing = current;
            }
            if(row)sameLine();
            if (NatOptionsUi.option("稳定后停止", stable)) { stable = !stable; editing = current; }
            NatOptionsUi.help("拖动范围 1～20。Ctrl + 单击可输入更大的正整数，仍受计算预算限制。每轮使用上一轮完整结果。确定性计算稳定后可以提前停止，抖动或随机采样仍会完成全部轮次。");
            if (rounds>SLIDER_ROUNDS) textWrapped("较高的迭代次数可能导致预览卡顿。");
            if (editing != null) {
                int selected=NatOptionsUi.actions("采用设置","取消修改");
                if (selected==0) {
                    propose.accept(new NatCOptions(rounds, stable).fragment());
                    editing = null;
                } else if (selected==1) editing = null;
            }
        } finally { popID(); }
    }
}
