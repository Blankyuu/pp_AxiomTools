package niuma.axiom;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import static niuma.axiom.NatCIterations.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.SmoothStroke.MAX_POINTS;
import static niuma.axiom.SmoothStroke.MAX_WORK;
import static niuma.axiom.SmoothStroke.MAX_CHANGES;
import static niuma.axiom.SmoothStroke.WARNING;

/** Client-thread pump. No world access, no history, no chain of earlier frames. */
final class NatCStep implements Step<Round> {
    static final long FRAME_NANOS = 3_000_000L;
    private final NatCIterations session;
    private final int rounds;
    private final boolean stopWhenStable;
    private final long estimate;
    private long used, slots;
    private Job job;
    private NatCContext context;
    private OneRound single;
    private Consumer<Progress> progress;
    private Stop lastStop;
    private volatile boolean aborted;
    private boolean closed, advancing, announced, childReady, summaryOnly;
    private String status;

    private int keyIndex;
    private Set<String> selected = new HashSet<>();
    private Iterator<String> columns = Collections.emptyIterator();
    private Map<P, State> previous = Map.of();
    private Step<Round> child;
    private Round pending, published;
    private Iterator<Map.Entry<P, State>> entries;
    private boolean same;
    private int number = 1;
    private P position;
    private State original, prior;
    private Iterator<Map.Entry<String, String>> attributes = Collections.emptyIterator();
    private boolean different;
    private int subindex;

    // Counts already performed work once. C additionally visits each group once and checks
    // up to one sparse entry per changed target each round. Neither cost belongs in extra.
    static long estimate(Estimate size, int rounds, long preparation) {
        require(rounds >= 1 && preparation >= 0, "轮数或预处理量无效");
        require(size.targets() >= 0 && size.targets() <= MAX_POINTS && size.keys() > 0
                && size.keys() <= MAX_SLOTS && size.taps() >= 0 && size.extraPerRound() >= 0,
                "目标数、属性组数或采样估算无效");
        long total;
        try {
            long samples = Math.multiplyExact(Math.multiplyExact(size.targets(), size.keys()), size.taps());
            long perRound = Math.addExact(Math.addExact(samples, size.extraPerRound()),
                    Math.min(size.targets(), MAX_CHANGES));
            total = Math.addExact(Math.addExact(preparation, size.keys()), Math.multiplyExact(rounds, perRound));
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("迭代工作量溢出，请缩小范围或减少轮数", overflow);
        }
        NatLimit.check(total <= MAX_WORK, "预计超过 2 亿次计算，请缩小范围或减少轮数");
        return total;
    }

    NatCStep(NatCIterations session, Job job, NatCOptions options, Estimate size, OneRound single,
             Consumer<Progress> progress, NatCContext context) {
        this.session = session;
        this.job = job;
        this.single = Objects.requireNonNull(single);
        this.progress = Objects.requireNonNull(progress);
        this.context = context;
        rounds = options.rounds();
        stopWhenStable = options.stable() && !size.stochastic() && job.base().jitter() == 0;
        require(size.targets() == job.original().targets().size() && size.keys() == job.keys().size(),
                "迭代估算与快照的目标数或属性组数不符");
        used = context.preparation();
        estimate = estimate(size, rounds, used);
        status = describe("准备迭代");
    }

    private String describe(String stage) {
        return stage + " · 第 " + number + "/" + rounds + " 轮 · 已计 " + used + " · 预计 " + estimate
                + (Math.max(used, estimate) > WARNING ? " · 超过 2000 万次，可按 Esc 取消" : "")
                + (summaryOnly ? " · 诊断明细超过 10 万条，已省略明细并保留汇总和全部变更" : "");
    }

    String status() { return status; }
    boolean done() { return published != null; }

    private void report(String stage, int finished) {
        status = describe(stage);
        progress.accept(new Progress(finished, rounds, status));
        check();
    }

    private void owner() {
        try { session.checkThread(); }
        catch (IllegalStateException wrongThread) { aborted = true; throw wrongThread; }
    }

    private void check() {
        if (aborted || closed) throw new CancellationException("迭代已取消");
        lastStop.check();
    }

    private void charge(Meter outer, long amount) {
        check();
        if (amount < 0 || amount > MAX_WORK - used) {
            aborted = true;
            if(amount<0)throw new IllegalStateException("实际迭代工作量无效");
            throw new NatLimit("迭代工作超过 2 亿次");
        }
        used += amount;
        try { outer.charge(amount); }
        catch (RuntimeException | Error bad) { aborted = true; throw bad; }
        check();
    }

    @Override public boolean advance(Slice frame) {
        owner();
        if (closed) throw new CancellationException("迭代已关闭");
        if (advancing) throw new IllegalStateException("迭代不能重入");
        advancing = true;
        try {
            long deadline = Math.min(frame.untilNanos(), System.nanoTime() + FRAME_NANOS);
            lastStop = Objects.requireNonNull(frame.stop());
            check();
            if (done()) return true;
            Slice slice = new Slice(deadline, () -> aborted || frame.stop().cancelled(),
                    n -> charge(frame.meter(), n));
            if (!slice.more()) return false;
            if (!announced) {
                announced = true;
                report("准备迭代", 0);
            }
            long before = used;
            while (slice.more()) {
                if (columns.hasNext() || keyIndex < job.keys().size()) {
                    prepare(slice);
                } else if (pending != null) {
                    if (verify(slice)) {
                        finishRound();
                        if (done()) return true;
                    }
                } else if (child == null) {
                    Frame input = new Frame(job, number, view(job.original(), previous));
                    child = Objects.requireNonNull(single.begin(input), "单轮计算未创建");
                    check();
                } else if (childReady) {
                    // Resume here if the child consumed the rest of the previous slice.
                    acceptChild();
                } else {
                    childReady = child.advance(slice);
                    check();
                    if (!childReady) break; // even a voluntary yield must end this slice
                }
            }
            check();
            if (used != before) report(pending == null ? "计算中" : "核对变更", number - 1);
            return false;
        } catch (RuntimeException | Error failure) {
            aborted = true;
            try { release(); }
            catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        } finally {
            advancing = false;
        }
    }

    // Even a wide binding or state is resumable. Count each additional batch of 32.
    private void prepare(Slice slice) {
        if (!columns.hasNext()) {
            var key = job.keys().get(keyIndex++);
            slots += (long) key.rows().size() * key.columns().size();
            require(slots <= MAX_SLOTS, "属性映射超过 200 万，整笔取消");
            columns = key.columns().iterator();
            subindex = 0;
        }
        if ((subindex++ & 31) == 0) slice.meter().charge(1);
        selected.add(columns.next());
    }

    private static Read view(Snapshot base, Map<P, State> net) {
        if (net.isEmpty()) return base;
        // All overlay entries passed the original writable and schema checks.
        return p -> {
            State state = net.get(p);
            return state == null ? base.at(p) : new Site(state, true, false, "");
        };
    }

    private void acceptChild() {
        pending = Objects.requireNonNull(child.result(), "单轮缺少结果");
        check();
        closeChild();
        check();
        Changes result = pending.result();
        require(pending.number() == number, "单轮结果的轮次不匹配");
        if (!job.original().stamp().equals(result.stamp()))
            throw new CancellationException("快照已失效，需重新预览");
        // The host should bound details while collecting them. For oversized input reuse
        // the immutable maps, never copy a long list or drop a real edit to fit diagnostics.
        summaryOnly = result.points().size() > MAX_CHANGES;
        if (summaryOnly) pending = new Round(number,
                new Changes(result.stamp(), result.changed(), List.of(), result.counts()));
        entries = result.changed().entrySet().iterator();
        same = stopWhenStable && previous.size() == result.changed().size();
    }

    /** One column per pump step. Equal net keys and all original-schema values imply equal full views. */
    private boolean verify(Slice slice) {
        if (!attributes.hasNext()) {
            if (!entries.hasNext()) return true;
            var entry = entries.next();
            position = entry.getKey();
            Site site = job.original().at(position);
            require(site.writable(), "单轮结果包含只读或无效位置");
            original = site.state();
            State state = entry.getValue();
            require(original.block().equals(state.block()) && !state.values().isEmpty()
                    && original.values().size() == state.values().size(), "方块类型或属性结构已改变");
            prior = same ? previous.get(position) : null;
            if (prior == null) same = false;
            attributes = state.values().entrySet().iterator();
            different = false;
            subindex = 0;
        }
        if ((subindex++ & 31) == 0) slice.meter().charge(1);
        var field = attributes.next();
        String name = field.getKey(), value = field.getValue();
        String old = original.values().get(name);
        require(old != null, "单轮结果含未知属性");
        if (!old.equals(value)) {
            require(selected.contains(name) && context.mayWrite().test(position, name),
                    "单轮结果改动了未选、固定或排除的属性");
            different = true;
        }
        if (same && !value.equals(prior.values().get(name))) same = false;
        if (!attributes.hasNext()) require(different, "单轮必须只返回相对原快照的净变更");
        return false;
    }

    private void finishRound() {
        check();
        entries = null;
        attributes = Collections.emptyIterator();
        position = null;
        original = prior = null;
        if (number == rounds || same) {
            report(same ? "结果已稳定" : "计算完成", number);
            published = pending;
            previous = Map.of();
        } else {
            previous = pending.result().changed();
            report("本轮完成", number);
            summaryOnly = false;
            number++;
        }
        pending = null;
    }

    @Override public Round result() {
        owner();
        if (published == null || closed) throw new IllegalStateException("无可用的最终结果");
        try {
            check();
            return published;
        } catch (RuntimeException | Error stale) {
            close();
            throw stale;
        }
    }

    private void closeChild() {
        var old = child;
        child = null;
        childReady = false;
        if (old != null) old.close();
    }

    private void release() {
        if (closed) return;
        closed = true;
        try { closeChild(); }
        finally {
            session.released(this);
            pending = published = null;
            previous = Map.of();
            entries = null;
            attributes = Collections.emptyIterator();
            columns = Collections.emptyIterator();
            selected = null;
            original = prior = null;
            job = null;
            context = null;
            single = null;
            progress = null;
            lastStop = null;
        }
    }

    @Override public void close() {
        owner();
        aborted = true;
        if (!advancing) release();
    }
}
