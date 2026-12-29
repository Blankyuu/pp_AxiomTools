package niuma.axiom;

import java.util.*;
import static niuma.axiom.SmoothSettings.require;

/** Unit vectors and an optional sparse sweep for the weighted circular L1 median. */
final class NatECircle {
    static final double BALANCE = 1e-12;
    private final int size, original;
    private final NatESum x = new NatESum(), y = new NatESum(), weight = new NatESum();
    private final TreeMap<Double, NatEEvent> events;
    private final NatESum cost = new NatESum(), slope = new NatESum();
    private Iterator<Map.Entry<Double, NatEEvent>> sweep;
    private double last, bestCost = Double.POSITIVE_INFINITY;
    private int best = -1;

    NatECircle(int size, int original, boolean median) {
        this.size = size;
        this.original = original;
        events = median ? new TreeMap<>() : null;
    }

    // Compensate signed sums, especially near opposite directions.
    private static final class NatESum {
        private double sum, correction;
        void add(double v) {
            double next = sum + v;
            correction += Math.abs(sum) >= Math.abs(v) ? (sum - next) + v : (v - next) + sum;
            sum = next;
        }
        double value() { return sum + correction; }
    }

    private static final class NatEEvent {
        final NatESum delta = new NatESum();
        boolean observed;
    }

    void add(int index, double w) {
        // Common power of two keeps even subnormal Gaussian taps precise for sin/cos
        // and the L1 sweep. P1 spatial weights are far below the overflow range.
        w *= 0x1.0p128;
        require(Double.isFinite(w), "循环样本权重超出计算范围");
        // Reduce to the first quadrant in integer units. Antipodes are exact negatives.
        int quarters = 4 * index;
        double angle = (StrictMath.PI / 2) * (quarters % size) / size;
        double c = w * StrictMath.cos(angle), s = w * StrictMath.sin(angle);
        switch (quarters / size) {
            case 0 -> { x.add(c);  y.add(s); }
            case 1 -> { x.add(-s); y.add(c); }
            case 2 -> { x.add(-c); y.add(-s); }
            case 3 -> { x.add(s);  y.add(-c); }
        }
        weight.add(w);
        if (events == null) return;

        // F(t) = sum w * min(|t-i|, N-|t-i|). Start at 0 with its RIGHT derivative.
        // Each observation adds +2w at i, -2w at its (possibly half-integer) antipode.
        cost.add(w * Math.min(index, size - index));
        slope.add(index == 0 || index * 2 > size ? w : -w);
        var at = events.computeIfAbsent((double) index, k -> new NatEEvent());
        at.observed = true;
        at.delta.add(2 * w);
        double opposite = (index + size * .5) % size;
        events.computeIfAbsent(opposite, k -> new NatEEvent()).delta.add(-2 * w);
    }

    boolean balanced() {
        double total = weight.value();
        require(Double.isFinite(total) && total > 0, "循环样本权重总和无效");
        return StrictMath.hypot(x.value(), y.value()) <= BALANCE * total;
    }

    double mean() {
        double t = StrictMath.atan2(y.value(), x.value()) * size / (2 * StrictMath.PI);
        // Do not turn atan2 round-off at an exact index into an extra legal candidate.
        double nearest = StrictMath.rint(t);
        return wrap(Math.abs(t - nearest) <= 8 * Math.ulp((double) size) ? nearest : t);
    }

    // One breakpoint per call, so the host can suspend or cancel during the sweep.
    boolean advanceMedian() {
        if (sweep == null) sweep = events.entrySet().iterator();
        var entry = sweep.next();
        double pos = entry.getKey();
        var e = entry.getValue();
        if (pos != 0) {
            cost.add((pos - last) * slope.value());
            slope.add(e.delta.value());
            last = pos;
        }
        if (e.observed) {
            int i = (int) pos;
            double f = cost.value();
            double tol = 32 * Math.ulp(weight.value() * size);
            if (best < 0 || f < bestCost - tol ||
                    (Math.abs(f - bestCost) <= tol && nearer(i, best))) {
                best = i;
                bestCost = f;
            }
        }
        return !sweep.hasNext();
    }

    private boolean nearer(int i, int j) {
        double a = Math.abs(delta(i)), b = Math.abs(delta(j));
        return a < b || (a == b && i < j);
    }

    int median() { return best; }

    // The two half-turn arcs tie. Always use increasing index in that case.
    private double delta(double target) {
        double d = target - original;
        if (d > size * .5) return d - size;
        if (d <= -size * .5) return d + size;
        return d;
    }

    double mix(double target, double strength, double jitter) {
        if (size == 1) return 0;
        double mixed = strength == 1 ? target : original + strength * delta(target);
        return wrap(mixed + jitter);
    }

    private double wrap(double t) {
        double r = t % size;
        if (r < 0) r += size;
        return r == size || r == 0 ? 0 : r;
    }
}
