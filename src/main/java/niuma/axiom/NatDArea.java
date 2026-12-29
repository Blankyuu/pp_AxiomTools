package niuma.axiom;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;

/** One client tool, at most one selection operation. No renderer, packet or history ownership. */
final class NatDArea implements Area, Read {
    private final Thread owner = Thread.currentThread();
    private final Supplier<Stamp> current;
    private final BooleanSupplier allowed;
    private NatDRun run;
    private NatDStep<?> pending;
    private boolean consumed;
    private Progress progress = new Progress(0, 0, "");
    private static final String STALE = "选区、设置、蒙版或读取快照已改变，请重新预览";

    NatDArea(Supplier<Stamp> current, BooleanSupplier allowed) {
        this.current = Objects.requireNonNull(current);
        this.allowed = Objects.requireNonNull(allowed);
    }

    private static final class NatDRun {
        final Stamp stamp;
        final Selection selection;
        final Read view;
        final int count;
        // All members (including rejected ones) come first, followed by read-only samples.
        final Map<P,Site> cells = new LinkedHashMap<>();
        final Map<String,Long> skipped = new LinkedHashMap<>();
        final ArrayList<P> excluded = new ArrayList<>();
        final List<P> rejected = Collections.unmodifiableList(excluded);
        List<P> targets;
        Changes preview;
        long work;
        boolean verified;
        NatDRun(Stamp stamp, Selection selection, Read view) {
            this.stamp = Objects.requireNonNull(stamp);
            this.selection = selection;
            this.view = Objects.requireNonNull(view);
            long n = selection.size();
            if (n < 0 || n > SmoothStroke.MAX_POINTS)
                throw new IllegalArgumentException("选区超过 25 万个位置，请缩小范围");
            count = (int)n;
        }
    }

    private void client() {
        if (owner != Thread.currentThread()) throw new IllegalStateException("只能在客户端操作选区");
    }

    private boolean matches(NatDRun op) {
        return run == op && op.stamp.equals(current.get()) && op.selection.size() == op.count;
    }

    private void check(NatDRun op) {
        if (op == null || !allowed.getAsBoolean() || !matches(op)) throw new CancellationException(STALE);
    }

    private NatDRun active() {
        client();
        check(run);
        return run;
    }

    Progress progress() { client(); return progress; }
    boolean heavy() { client(); return run != null && run.work > SmoothStroke.WARNING; }
    Map<String,Long> skipped() { return Collections.unmodifiableMap(active().skipped); }
    // Original members rejected by D, kept separate from read-only edge samples.
    List<P> excluded() { return active().rejected; }
    Map<P,Site> cells() { return Collections.unmodifiableMap(active().cells); }

    /** Plan calls this for additional, already budgeted reads before it seals the snapshot. */
    public Site at(P p) {
        NatDRun op = active();
        if (op.targets == null) throw new IllegalStateException("请先完成选区枚举");
        Site hit = op.cells.get(p);
        if (hit != null) return hit;
        if (op.preview != null) throw new IllegalStateException("不能扩展已显示的快照");
        if (op.cells.size() >= SmoothStroke.MAX_READS)
            throw new IllegalStateException("读取快照超过 60 万个位置，请缩小范围");
        if (op.selection.contains(p)) throw new CancellationException(STALE);
        Site value = normalize(op.view.at(p), false);
        op.cells.put(p, value);
        return value;
    }

    private static Site normalize(Site s, boolean member) {
        if (s.target() && (!member || !s.valid()))
            return new Site(s.state(), false, s.air(), s.reason());
        return s;
    }

    /** Closing a finished step releases its resources but leaves the operation available
     * for the next phase. A stale or closed step can never resume a newer operation. */
    private abstract class NatDStep<T> implements Step<T> {
        final NatDRun op = run;
        private boolean closed, done;
        T value;
        abstract boolean advancePart(Slice slice);
        void release() {}

        public final boolean advance(Slice slice) {
            client();
            if (closed || op != run) throw new CancellationException(STALE);
            if (done) return true;
            try {
                slice.stop().check();
                check(op);
                if (!slice.more()) return false;
                // Include the plan's charges and all D phases in one non-resetting total.
                Meter meter = cost -> {
                    if (cost < 0 || cost > SmoothStroke.MAX_WORK - op.work)
                        throw new IllegalStateException("本次计算超过 2 亿次，请缩小选区或邻域");
                    slice.meter().charge(cost);
                    op.work += cost;
                };
                boolean complete = advancePart(new Slice(slice.untilNanos(),slice.stop(),meter));
                slice.stop().check();
                check(op);
                if (complete) {
                    done = true;
                    pending = null;
                    release();
                }
                return complete;
            } catch (RuntimeException | Error failure) {
                if (op == run) cancel();
                throw failure;
            }
        }

        public final T result() {
            client();
            if (!done || closed || op != run) throw new IllegalStateException("步骤已关闭或尚未完成");
            check(op);
            return value;
        }

        public final void close() {
            client();
            if (closed) return;
            closed = true;
            if (!done && pending == this) { pending = null; run = null; }
            if (!done) release();
        }
    }

    private <T> Step<T> start(NatDStep<T> step) {
        if (pending != null) throw new IllegalStateException("上一步尚未完成");
        pending = step;
        return step;
    }

    @Override public Step<List<P>> targets(Stamp stamp, Selection selection, Read view) {
        client();
        cancel();
        consumed = false;
        var next = new NatDRun(stamp, selection, view);
        run = next;
        progress = new Progress(0, next.count, "读取选区");
        return start(new NatDStep<>() {
            final List<P> points = new ArrayList<>();
            Iterator<P> cursor;
            int visited;

            boolean advancePart(Slice slice) {
                if (cursor == null) cursor = op.count == 0 ? Collections.emptyIterator() : op.selection.positions();
                while (slice.more()) {
                    if (cursor instanceof NatDSelection.NatDRows rows && !rows.prepare(slice)) break;
                    if (!cursor.hasNext()) {
                        if (op.cells.size() != op.count) throw new CancellationException(STALE);
                        value = op.targets = Collections.unmodifiableList(points);
                        progress = new Progress(op.count, op.count, "选区已读取");
                        return true;
                    }
                    slice.meter().charge(1);
                    P p = Objects.requireNonNull(cursor.next());
                    if (++visited > SmoothStroke.MAX_POINTS || !op.selection.contains(p))
                        throw new CancellationException(STALE);
                    if (op.cells.containsKey(p)) continue;
                    if (op.cells.size() >= op.count) throw new CancellationException(STALE);
                    Site site = normalize(op.view.at(p), true);
                    op.cells.put(p, site);
                    if (site.writable()) points.add(p);
                    else {
                        op.excluded.add(p);
                        op.skipped.merge(site.valid() ? "D_READ_ONLY" : site.reason(), 1L, Long::sum);
                    }
                }
                progress = new Progress(op.cells.size(), op.count, "读取选区");
                return false;
            }
        });
    }

    @Override public Step<Changes> preview(Stamp stamp, List<P> targets, Plan plan, Consumer<Progress> report) {
        NatDRun op = active();
        if (!op.stamp.equals(stamp) || targets == null || targets != op.targets || op.preview != null)
            throw new IllegalArgumentException("请使用本次选区的完整目标列表");
        progress = new Progress(0, targets.size(), "计算预览");
        return start(new NatDStep<>() {
            Step<Changes> computation;
            Iterator<Map.Entry<P,State>> changes;
            int checked;

            void release() {
                if (computation != null) {
                    var child = computation;
                    computation = null;
                    child.close();
                }
            }

            boolean advancePart(Slice slice) {
                if (value == null) {
                    if (targets.isEmpty()) {
                        value = new Changes(stamp, Map.of(), List.of(), Map.of());
                    } else {
                        if (computation == null) {
                            computation = Objects.requireNonNull(plan.preview(stamp, targets, p -> {
                                if (run != op) throw new CancellationException(STALE);
                                report.accept(progress = p);
                            }));
                        }
                        if (!computation.advance(slice)) return false;
                        value = Objects.requireNonNull(computation.result());
                        release();
                    }
                    if (!stamp.equals(value.stamp())) throw new CancellationException(STALE);
                    changes = value.changed().entrySet().iterator();
                }
                while (changes.hasNext()) {
                    if (!slice.more()) {
                        report.accept(progress = new Progress(checked, value.changed().size(), "检查变更"));
                        return false;
                    }
                    slice.meter().charge(1);
                    var entry = changes.next();
                    P p = entry.getKey();
                    Site s = op.cells.get(p);
                    State after = entry.getValue();
                    if(s!=null&&op.view instanceof NatDRead nativeView&&nativeView.vertical(p,s,after)){
                        checked++;continue;
                    }
                    if (s == null || !s.writable() || !op.selection.contains(p) ||
                        s.state().equals(after) || !s.state().block().equals(after.block()) ||
                        !s.state().values().keySet().equals(after.values().keySet()) ||
                        (op.view instanceof NatDRead nativeView && !nativeView.accepts(p, s.state(), after)))
                        throw new IllegalArgumentException("预览包含越界或非法变更，已取消整次操作");
                    checked++;
                }
                op.preview = value;
                report.accept(progress = new Progress(checked, checked, "预览完成"));
                return true;
            }
        });
    }

    /** Caller starts this only after displaying the exact preview and receiving confirmation.
     * Recheck every member, skipped site and additional read with a fresh live view. */
    Step<Changes> verify(Changes shown, Read live) {
        NatDRun op = active();
        if (shown == null || shown != op.preview || op.verified || shown.changed().isEmpty())
            throw new IllegalArgumentException("没有可复核的选区预览");
        progress = new Progress(0, op.cells.size(), "复核选区和快照");
        return start(new NatDStep<>() {
            final Iterator<Map.Entry<P,Site>> reads = op.cells.entrySet().iterator();
            int checked;

            boolean advancePart(Slice slice) {
                while (reads.hasNext()) {
                    if (!slice.more()) {
                        progress = new Progress(checked, op.cells.size(), "复核选区和快照");
                        return false;
                    }
                    slice.meter().charge(1);
                    var e = reads.next();
                    P p = e.getKey();
                    boolean member = checked < op.count;
                    if (member != op.selection.contains(p) || !e.getValue().equals(normalize(live.at(p), member)))
                        throw new CancellationException(STALE);
                    checked++;
                }
                value = shown;
                op.verified = true;
                progress = new Progress(checked, checked, "复核完成");
                return true;
            }
        });
    }

    @Override public Result apply(Changes shown, Stop stop, Commit gate) {
        client();
        if (consumed) return Result.ALREADY_SENT;
        NatDRun op = run;
        if (op == null) return Result.CANCELLED;
        if (shown == null || op.preview != shown) return Result.STALE;
        try {
            if (stop.cancelled()) return Result.CANCELLED;
            if (!allowed.getAsBoolean()) return Result.DENIED;
            if (!matches(op)) return Result.STALE;
            if (shown.changed().isEmpty()) return Result.EMPTY;
            if (!op.verified || pending != null) return Result.INVALID;
            // Consume before crossing the boundary, even on re-entry or uncertain delivery.
            consumed = true;
            return Objects.requireNonNull(gate.confirm(shown,
                () -> stop.cancelled() || !allowed.getAsBoolean() || !matches(op)));
        } finally {
            if (op == run) cancel();
        }
    }

    @Override public void cancel() {
        client();
        run = null;
        var step = pending;
        pending = null;
        if (step != null) step.close();
    }
}
