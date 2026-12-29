package niuma.axiom;

import java.util.*;
import net.minecraft.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.SmoothStroke.Reason;

/** Live, client-only view. Use a fresh SmoothWorld for confirmation to reacquire both masks. */
final class NatDRead implements Read {
    private final Thread owner = Thread.currentThread();
    private final Selection members;
    private final SmoothStroke.Access access;
    private final SmoothSettings frozen;
    private final NatFRegistry registry;
    private final Map<class_2680,State> serialized=new IdentityHashMap<>();

    NatDRead(Selection members, SmoothStroke.Access access, SmoothSettings frozen) {
        this.members = members;
        this.access = access;
        this.frozen = frozen;
        registry = access instanceof NatReadSet reads?reads.registry:new NatFRegistry(frozen);
    }

    private void check() {
        if (owner != Thread.currentThread()) throw new IllegalStateException("只能在客户端核对方块");
    }

    public Site at(P p) {
        check();
        boolean inside = members.contains(p);
        if (!inside && !frozen.edge) return excluded(Reason.MASK, false);
        var raw = access.state(p); // SmoothWorld: world height, FULL and load=false
        if (raw == null) return Site.UNKNOWN;
        if (!access.mask(p)) return excluded(Reason.MASK, false);
        if (raw.method_26215()) return excluded(Reason.TYPE, true);
        var block = raw.method_26204();
        if (raw.method_31709() || access.protectedData(p, raw)) return excluded(Reason.DATA, false);
        State state = serialized.computeIfAbsent(raw,NatDRead::serialize);
        if (!registry.admit(block)) return new Site(state, false, false, Reason.TYPE.name());
        // Native masks include selection by default. Never override a veto to extend the edge.
        return new Site(state, inside, false, "");
    }

    private static Site excluded(Reason reason, boolean air) {
        return new Site(null, false, air, reason.name());
    }

    private static State serialize(class_2680 state) {
        var values = new LinkedHashMap<String,String>();
        state.method_11656().forEach((key, value) -> {
            if (values.put(key.method_11899(), key.method_11901(value)) != null)
                throw new IllegalStateException("方块属性重名，无法完整核对");
        });
        return new State(Presets.key(state.method_26204()), values);
    }

    // Extra check of the host's final rows. Per-key constraints, stability and safe skips
    // belong in the host plan and final Commit. Never silently edit a displayed Changes.
    boolean accepts(P p, State before, State after) {
        check();
        var block = registry.block(before.block());
        var state = access.state(p);
        if (state == null || state.method_26204() != block || !before.equals(serialize(state))) return false;
        var enabled = registry.columns(before.block());
        if (enabled == null || !before.block().equals(after.block()) ||
            !before.values().keySet().equals(after.values().keySet())) return false;
        for (var entry : after.values().entrySet())
            if (!enabled.contains(entry.getKey()) && !entry.getValue().equals(before.values().get(entry.getKey())))
                return false;
        state = registry.apply(state, after.values()).orElse(null);
        return state != null && state.method_26204() == block && !state.method_31709()
            && !access.protectedData(p, state) && after.equals(serialize(state));
    }
    boolean vertical(P p,Site original,State after){
        check();
        if(!(access instanceof NatReadSet r)||!after.equals(r.vertical.get(p))||!members.contains(p))return false;
        boolean type=after.equals(NatVertical.AIR)?original.writable():original.air();
        return type&&r.reject(p,after).isEmpty();
    }
}
