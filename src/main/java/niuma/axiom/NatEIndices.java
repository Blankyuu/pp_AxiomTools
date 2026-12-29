package niuma.axiom;

import java.util.*;
import java.util.function.IntPredicate;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.*;

/** P1. Samples already contain spatial and coordinate weights. Only the output uses Row.w(). */
final class NatEIndices implements Indices {
    private final Set<String> layerKeys;

    NatEIndices() { this(Set.of()); }

    // Optional for the 1.0.7 host only. Never infer layers from a property name or group ID.
    NatEIndices(Set<String> standardLayerIds) {
        layerKeys = Set.copyOf(standardLayerIds);
    }

    @Override public Pick solve(Query q, List<Sample> samples, IntPredicate eligible, Draw random) {
        try (var step = begin(q, samples, eligible, random)) {
            step.advance(new Slice(Long.MAX_VALUE, () -> false, n -> {}));
            return step.result();
        }
    }

    /** Use the same state machine with the host Slice on the frame path. Keep samples immutable. */
    NatEStep begin(Query q, List<Sample> samples, IntPredicate eligible, Draw random) {
        return new NatEStep(q, samples.iterator(), eligible, random, layerKeys.contains(q.key().id()));
    }

    static final class NatEStep implements Step<Pick> {
        long validSamples;
        final Key key;
        final Params p;
        final int current, size;
        final double shift;
        final boolean surface;
        final Draw draw;
        NatECircle circle;
        final TreeMap<Double, Double> histogram;
        Iterator<Sample> samples;
        Iterator<Map.Entry<Double, Double>> bins;
        IntPredicate eligible;
        boolean neighbor, closed;
        double total, sum, partial;
        Pick result;
        double unclamped=Double.NaN;

        NatEStep(Query q, Iterator<Sample> samples, IntPredicate eligible, Draw draw, boolean layers) {
            this.samples = samples;
            this.eligible = Objects.requireNonNull(eligible);
            this.draw = draw;
            key = q.key();
            p = q.frame().job().base();
            current = q.current();
            size = key.rows().size();
            require(draw.jitter() >= 0 && draw.jitter() < 1 && draw.choice() >= 0 && draw.choice() < 1,
                    "抖动与采样随机数须在 [0,1) 内");
            if (key.ring()) NatESettings.checkRing(key, p);
            shift = p.offset()!=Offset.OFF && p.convertHeight() ? key.height() : 0;
            surface = layers && shift != 0;
            boolean median = p.algorithm() == Algorithm.Median;
            circle = key.ring() ? new NatECircle(size, current, median) : null;
            histogram = !key.ring() && median ? new TreeMap<>() : null;
        }

        @Override public boolean advance(Slice slice) {
            if (closed) throw new IllegalStateException("索引计算已关闭");
            try {
                while (result == null) {
                    if (!slice.more()) return false;
                    slice.meter().charge(1);
                    if (current < 0 || current >= size) {
                        result = new Pick(current, -1, "OMITTED");
                    } else if (samples != null && samples.hasNext()) {
                        add(samples.next());
                    } else if (samples != null) {
                        samples = null;
                        finishSamples();
                    } else if (circle != null) {
                        if (circle.advanceMedian()) choose(circle.median());
                    } else {
                        var e = bins.next();
                        partial += e.getValue();
                        if (partial >= total * .5 || !bins.hasNext()) choose(e.getKey());
                    }
                }
                slice.stop().check();
                return true;
            } catch (RuntimeException failed) {
                close();
                throw failed;
            }
        }

        private void add(Sample hit) {
            int i = hit.index();
            var tap = hit.tap();
            double w = tap.weight();
            require(i >= 0 && i < size && Double.isFinite(w) && w >= 0, "样本索引或权重无效");
            double j = i + shift * tap.y();
            if (p.algorithm() == Algorithm.Bilateral) {
                double d = Math.abs((surface ? j : i) - current);
                if (circle != null) d = Math.min(d, size - d);
                w *= StrictMath.exp(-d * d / (2 * p.sigmaIndex() * p.sigmaIndex()));
            }
            if (w <= 0) return;
            validSamples++;
            if (tap.x() != 0 || tap.y() != 0 || tap.z() != 0) neighbor = true;
            if (circle != null) {
                circle.add(i, w);
            } else {
                // Preserve the exact addition order, signed Y and lower weighted median of 1.0.6.
                total += w;
                if (histogram == null) sum += w * j;
                else histogram.merge(j, w, Double::sum);
            }
        }

        private void finishSamples() {
            if (!neighbor || p.mix() == 0) result = new Pick(current, -1, neighbor ? "SAME" : "ALONE");
            else if (circle != null) {
                if (circle.balanced()) result = new Pick(current, -1, "E_BALANCED");
                else if (p.algorithm() != Algorithm.Median) choose(circle.mean());
            } else if (histogram != null) bins = histogram.entrySet().iterator();
            else choose(sum / total);
        }

        private void choose(double target) {
            double noise = p.jitter() * (2 * draw.jitter() - 1);
            unclamped = circle != null ? circle.mix(target, p.mix(), noise)
                    : (1 - p.mix()) * current + p.mix() * target + noise;
            double t = circle != null ? unclamped : Math.clamp(unclamped,0,size-1);
            require(Double.isFinite(t), "连续索引无效");
            if (key.bool()) {
                int i = t >= key.threshold() ? 1 : 0;
                result = pick(t, eligible.test(i) ? i : -1);
                return;
            }
            int lo = (int) Math.floor(t);
            int hi = (int) Math.ceil(t);
            if (hi == size) hi = 0;
            boolean lower = eligible.test(lo);
            boolean upper = lo == hi ? lower : eligible.test(hi);
            double a = lower ? key.rows().get(lo).w() : 0;
            double b = upper ? key.rows().get(hi).w() : 0;
            if (!lower && !upper) result = pick(t, -1);
            else if (a == 0 && b == 0) result = pick(t, -2);
            else if (lo == hi || b == 0) result = pick(t, lo);
            else if (a == 0) result = pick(t, hi);
            else {
                double chance = SmoothKernel.probabilityUpper(t, a, b);
                if (Double.isNaN(chance)) { // Both distance products underflowed.
                    double scale = Math.max(a, b);
                    chance = SmoothKernel.probabilityUpper(t, a / scale, b / scale);
                }
                result = pick(t, draw.choice() < chance ? hi : lo);
            }
        }

        private static Pick pick(double t, int i) {
            return new Pick(t, i, i >= 0 ? "" : i == -2 ? "ZERO" : "ILLEGAL");
        }

        @Override public Pick result() {
            if (closed || result == null) throw new IllegalStateException("索引计算未完成或已关闭");
            return result;
        }

        @Override public void close() {
            closed = true;
            samples = null;
            eligible = null;
            bins = null;
            circle = null;
            if (histogram != null) histogram.clear();
        }
    }
}
