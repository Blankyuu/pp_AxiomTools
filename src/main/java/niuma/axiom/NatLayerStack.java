package niuma.axiom;

import java.util.*;
import net.minecraft.class_2680;
import net.minecraft.class_2769;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatVertical.AIR;

/** Check the final preview, including ordinary in-range edits and post-removal smoothing. */
final class NatLayerStack {
    private final NatEngine engine;
    private final NatReadSet reads;
    private final Map<P,State> rows;
    private final Map<String,Long> counts;
    private final Set<Long> flow,blocked=new HashSet<>(),packed=new HashSet<>();
    private final Set<P> adjusted=new HashSet<>();
    private final Map<class_2769,Integer> maxima=new IdentityHashMap<>();
    private final Iterator<P> changes,targets;
    private Iterator<P> cleanup;
    private record Layer(int value,int max){}
    NatLayerStack(NatEngine engine,NatReadSet reads,Map<P,State> rows,
                  Set<Long> flow,Map<String,Long> counts){
        this.engine=engine;this.reads=reads;this.rows=rows;this.flow=flow;this.counts=counts;
        changes=List.copyOf(rows.keySet()).iterator();
        targets=engine.job().original().targets().iterator();
    }
    private static long column(P p){return ((long)p.x()<<32)^(p.z()&0xffffffffL);}
    private static P at(P p,int dy){return new P(p.x(),Math.addExact(p.y(),dy),p.z());}
    boolean adjusted(P p){return adjusted.contains(p)||blocked.contains(column(p));}
    private int maximum(class_2769 prop){
        if(prop.method_11902()!=Integer.class)return 0;
        var domain=prop.method_11898();
        int max=domain.size();
        if(max<2)return 0;
        for(var v:domain)if(!(v instanceof Integer i)||i<1||i>max)return 0;
        return max;
    }
    private Layer layer(class_2680 raw){
        if(raw==null||raw.method_26215())return null;
        for(var e:raw.method_11656().entrySet()){
            if(!e.getKey().method_11899().equals("layers"))continue;
            int max=maxima.computeIfAbsent(e.getKey(),this::maximum);
            if(max!=0)return new Layer((Integer)e.getValue(),max);
        }
        return null;
    }
    private class_2680 after(P p){
        State row=rows.get(p);
        return row==null?reads.state(p):reads.resolve(p,row);
    }
    private State with(State src,int n){
        if(n==0)return AIR;
        var props=new HashMap<>(src.values());
        props.put("layers",Integer.toString(n));
        return new State(src.block(),props);
    }
    private void stage(P p,State next){
        if(engine.job().original().at(p).state().equals(next))rows.remove(p);
        else rows.put(p,next);
        adjusted.add(p);
    }
    private boolean pack(P lo,P hi,Layer bottom,Layer top){
        long col=column(lo);
        if(flow.contains(col)||packed.contains(col)||engine.core(lo)!=engine.core(hi))return false;
        var original=engine.job().original();
        var a=original.at(lo);var b=original.at(hi);
        if(!a.writable()||!b.writable())return false;
        State low=rows.getOrDefault(lo,a.state()), high=rows.getOrDefault(hi,b.state());
        if(!with(low,top.value()).equals(high))return false;
        var above=after(at(hi,1));
        if(above==null||!above.method_26215())return false;
        int total=Math.addExact(bottom.value(),top.value());
        State l=with(low,Math.min(bottom.max(),total)),h=with(high,Math.max(0,total-bottom.max()));
        if(!engine.canPack(lo,l)||!engine.canPack(hi,h)||!reads.reject(lo,l).isEmpty())return false;
        if(h.equals(AIR))reads.vertical.put(hi,AIR);
        if(!reads.reject(hi,h).isEmpty()){
            if(h.equals(AIR))reads.vertical.remove(hi);
            return false;
        }
        stage(lo,l);stage(hi,h);
        NatLimit.check(rows.size()<=SmoothStroke.MAX_CHANGES,"修改超过十万，请缩小范围");
        packed.add(col);
        return true;
    }
    // Inspect both sides even for a masked neighbour. Reading a neighbour never
    // grants permission to write it. Reject a conflicting column as one unit.
    private void pair(P lo){
        if(blocked.contains(column(lo)))return;
        var raw=after(lo);
        var bottom=layer(raw);
        boolean removed=AIR.equals(rows.get(lo))&&layer(reads.state(lo))!=null;
        if(bottom==null&&!removed&&raw!=null)return;
        if(bottom!=null&&bottom.value()==bottom.max())return;
        var hi=at(lo,1);
        var upper=after(hi);
        var top=layer(upper);
        if(top==null&&upper!=null)return;
        if(bottom!=null&&top!=null&&pack(lo,hi,bottom,top))return;
        // In a taller stack keep existing full supports intact. A protected
        // top never grants permission to erase or lower its support.
        if(bottom!=null&&!flow.contains(column(lo))&&rows.containsKey(lo)){
            var before=layer(reads.state(lo));
            if(before!=null&&before.value()==before.max()){
                rows.remove(lo);adjusted.add(lo);
                counts.merge("LAYER_SUPPORT",1L,Long::sum);
                return;
            }
        }
        if(rows.containsKey(lo)||rows.containsKey(hi))blocked.add(column(lo));
    }
    private void cost(Slice slice){reads.charge(1);slice.meter().charge(1);}
    boolean advance(Slice slice){
        while(changes.hasNext()){
            if(!slice.more())return false;
            cost(slice);
            var p=changes.next();
            if(layer(reads.state(p))==null&&layer(after(p))==null)continue;
            pair(p);pair(at(p,-1));
        }
        // A pre-existing 1+1 pair may produce no net single-cell changes.
        while(targets.hasNext()){
            if(!slice.more())return false;
            cost(slice);
            var p=targets.next();
            if(!rows.containsKey(p)&&engine.job().original().at(p).writable()
               &&engine.job().original().at(at(p,1)).writable())pair(p);
        }
        if(cleanup==null)cleanup=rows.keySet().iterator();
        while(cleanup.hasNext()){
            if(!slice.more())return false;
            cost(slice);
            var p=cleanup.next();
            if(blocked.contains(column(p))){
                cleanup.remove();
                reads.vertical.remove(p);
            }
        }
        if(!blocked.isEmpty())counts.merge("VERTICAL_BLOCKED",(long)blocked.size(),Long::sum);
        if(!packed.isEmpty())counts.put("LAYER_PACKED",packed.stream().filter(k->!blocked.contains(k)).count());
        counts.put("REMOVED",reads.vertical.values().stream().filter(AIR::equals).count());
        counts.put("ADDED",reads.vertical.size()-counts.get("REMOVED"));
        return true;
    }
}
