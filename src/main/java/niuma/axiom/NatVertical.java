package niuma.axiom;

import java.util.*;
import java.util.function.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.SmoothSettings.require;

/** Resolve vertical edits only after the final Jacobi round. Everything remains one preview and one commit. */
final class NatVertical implements Step<Changes> {
    static final State AIR=new State("minecraft:air",Map.of());
    private final NatEngine engine;
    private final NatReadSet reads;
    private final List<P> targets;
    private final long volume;
    private final Consumer<Progress> progress;
    private final BooleanSupplier valid;
    private final Iterator<Map.Entry<P,NatEngine.Overflow>> todo;
    private final Map<P,State> rows;
    private final Set<P> holes=new LinkedHashSet<>(),lower=new LinkedHashSet<>();
    private final Map<String,Long> counts;
    private final Map<Long,Map.Entry<P,NatEngine.Overflow>> columns=new LinkedHashMap<>();
    private Iterator<Map.Entry<P,NatEngine.Overflow>> edits;
    private NatSession second;
    private Changes result;
    private Iterator<P> merging;
    private NatLayerStack stacks;
    NatVertical(NatEngine engine,NatReadSet reads,List<P> targets,long volume,
                Consumer<Progress> progress,BooleanSupplier valid){
        this.engine=engine;this.reads=reads;this.targets=targets;this.volume=volume;
        this.progress=progress;this.valid=valid;
        reads.vertical.clear();
        todo=engine.overflow.entrySet().iterator();
        rows=new LinkedHashMap<>(engine.result().changed());
        counts=new HashMap<>(engine.result().counts());
    }
    private void count(String code){counts.merge(code,1L,Long::sum);}
    private static P offset(P p,int dy){return new P(p.x(),Math.addExact(p.y(),dy),p.z());}
    private boolean authorize(P p,State after){
        reads.vertical.put(p,after);
        if(!reads.reject(p,after).isEmpty()){reads.vertical.remove(p);return false;}
        rows.put(p,after);
        NatLimit.check(rows.size()<=SmoothStroke.MAX_CHANGES,"修改超过十万，请缩小范围");
        return true;
    }
    // Gradient underflow carries the residual indices into the existing
    // lower block. Do not run a smoothing kernel over the painted ramp.
    private void remainder(P q,State before,NatEngine.Overflow flow){
        var values=new LinkedHashMap<>(rows.getOrDefault(q,before).values());
        for(var e:flow.remainder().entrySet()){
            var row=engine.remaining(e.getKey(),before,e.getValue());
            if(row.isPresent())values.putAll(row.get().values());
        }
        var after=new State(before.block(),values);
        if(after.equals(before)){rows.remove(q);return;}
        if(!reads.reject(q,after).isEmpty()){count("VERTICAL_BLOCKED");return;}
        lower.add(q);rows.put(q,after);count("H_LOWER");
        NatLimit.check(rows.size()<=SmoothStroke.MAX_CHANGES,"修改超过十万，请缩小范围");
    }
    private void apply(P p,NatEngine.Overflow flow){
        var src=reads.cell(p);
        if(src.raw()==null||src.data()||!src.member()||!src.mask())return;
        if(flow.remove()){
            if(!authorize(p,AIR)){count("VERTICAL_BLOCKED");return;}
            holes.add(p);count("REMOVED");
            var q=offset(p,-1);
            // An exterior deletion must never rewrite the gradient beneath it.
            if(engine.gradient()&&!engine.core(p)&&engine.core(q))return;
            var neighbor=reads.site(q,true);
            if(neighbor.writable()&&(reads.s.cross||reads.state(q).method_26204()==src.raw().method_26204())){
                if(engine.gradient())remainder(q,neighbor.state(),flow);
                else if(engine.compatible(flow.key(),neighbor.state()))lower.add(q);
            }
        }else{
            var q=offset(p,1);
            var dest=reads.cell(q);
            if(dest.raw()==null||!dest.raw().method_26215()||!dest.member()||!dest.mask()||dest.data()){
                count("VERTICAL_BLOCKED");return;
            }
            var start=rows.getOrDefault(p,reads.registry.read(src.raw()));
            var values=new LinkedHashMap<>(start.values());values.putAll(flow.carry());
            if(authorize(q,new State(start.block(),values)))count("ADDED");else count("VERTICAL_BLOCKED");
        }
    }
    boolean authorized(P p,State s){
        return s!=null&&(s.equals(reads.vertical.get(p))||lower.contains(p)&&s.equals(rows.get(p)));
    }
    public boolean advance(Slice slice){
        if(result!=null)return true;
        while(todo.hasNext()){
            if(!slice.more())return false;
            reads.charge(1);slice.meter().charge(1);
            // Prefer the core, then the highest position per column. Do not sort a whole brush on a render tick.
            var e=todo.next();P p=e.getKey();
            long column=((long)p.x()<<32)^(p.z()&0xffffffffL);
            var prev=columns.get(column);
            if(prev!=null)count("VERTICAL_CONFLICT");
            boolean priority=prev!=null&&engine.gradient()&&engine.core(p)!=engine.core(prev.getKey());
            if(prev==null||(priority?engine.core(p):p.y()>prev.getKey().y()))columns.put(column,e);
        }
        if(edits==null)edits=columns.values().iterator();
        while(edits.hasNext()){
            if(!slice.more())return false;
            reads.charge(1);slice.meter().charge(1);
            var e=edits.next();apply(e.getKey(),e.getValue());
        }
        if(!engine.gradient()&&!lower.isEmpty()){
            if(second==null){
                var next=new LinkedHashSet<P>();
                if(!reads.s.edge)next.addAll(targets);
                next.removeAll(holes);next.addAll(lower);
                second=new NatSession(engine.result().stamp(),List.copyOf(next),reads,null,Set.of(),volume,
                    null,null,progress,valid,unused->{throw new IllegalStateException("下层复算不得单独提交");});
                second.afterRemoval(holes);
            }
            if(!second.advance(slice))return false;
            if(merging==null)merging=lower.iterator();
            while(merging.hasNext()){
                if(!slice.more())return false;
                var p=merging.next();var state=second.result().changed().get(p);
                if(state==null)rows.remove(p);else rows.put(p,state);
                count("RESMOOTHED");
            }
        }
        if(engine.layerEdits()||!engine.overflow.isEmpty()){
            if(stacks==null)stacks=new NatLayerStack(engine,reads,rows,columns.keySet(),counts);
            if(!stacks.advance(slice))return false;
        }
        if(engine.gradient()){
            long core=rows.keySet().stream().filter(engine::core).count();
            counts.put("H_CHANGED",(long)rows.size());
            counts.put("H_CORE_CHANGED",core);
            counts.put("H_EDGE_CHANGED",rows.size()-core);
        }
        counts.put("changed",(long)rows.size());
        counts.put("skipped",Math.max(0L,targets.size()-rows.size()+counts.getOrDefault("ADDED",0L)));
        var first=engine.result();
        var details=new ArrayList<Diagnostic>();
        for(var d:first.points())if(!lower.contains(d.pos())&&!reads.vertical.containsKey(d.pos())
            &&(stacks==null||!stacks.adjusted(d.pos())))details.add(d);
        if(second!=null)for(var d:second.result().points())
            if(lower.contains(d.pos())&&(stacks==null||!stacks.adjusted(d.pos()))&&details.size()<SmoothStroke.MAX_CHANGES)details.add(d);
        result=new Changes(first.stamp(),rows,details,counts);
        return true;
    }
    public Changes result(){return Objects.requireNonNull(result);}
    public void close(){if(second!=null)second.close();}
}
