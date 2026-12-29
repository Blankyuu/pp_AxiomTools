package niuma.axiom;

import java.util.List;
import java.util.OptionalDouble;
import niuma.axiom.NatCIterations.NatCOptions;
import niuma.axiom.ParallelApi.GradientPath;
import niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatHSettings.*;

public final class Smoke {
    static void expect(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    static OptionalDouble line(int x, boolean clamp, boolean reverse) {
        var settings = new Config(Mode.LINE, clamp, reverse, .5, LINEAR);
        var path = new GradientPath(List.of(new P(0, 64, 0), new P(8, 64, 0)), settings.fragment());
        return new NatHGradient().map(path, new P(x, 64, 0));
    }

    public static void main(String[] args) {
        expect(line(2, true, false).orElseThrow() == .25, "linear interpolation");
        expect(line(2, true, true).orElseThrow() == .75, "reverse");
        expect(line(-1, true, false).isEmpty(), "clip before start");
        expect(line(9, true, false).isEmpty(), "clip after end");
        expect(line(9, false, false).orElseThrow() == 1, "extend endpoint");
        var options = new NatCOptions(137, true);
        expect(options.equals(NatCOptions.parse(options.fragment())), "iteration settings");
        try {
            new NatCOptions(0, false);
            throw new AssertionError("zero rounds accepted");
        } catch (IllegalArgumentException expected) {
            System.out.println("OK: 5 gradient and 2 iteration checks");
        }
    }
}
