package niuma.axiom;

import java.util.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatBSettings.*;
import static niuma.axiom.SmoothSettings.require;

/** Confined to one job and its serial rounds. No live editor or world access. */
final class NatBPolicy implements Policy {
    private final Job job;
    private final Map<String,Rule> rules;
    private final Set<P> anchors;
    private final Set<Key> planned=Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Key,Map<P,Mode>> originalModes=new IdentityHashMap<>();
    private final Map<String,Long> rejected=new TreeMap<>();
    private int classified;

    NatBPolicy(Job job,Map<String,Rule> rules,Set<P> anchors) {
        this.job=job;
        planned.addAll(job.keys());
        this.rules=Map.copyOf(rules);
        this.anchors=Set.copyOf(anchors);
    }
    private Rule rule(Query q) {
        require(q.frame().job()==job && planned.contains(q.key()),"状态规则与当前操作不匹配");
        return rules.getOrDefault(q.key().id(),DEFAULT);
    }
    private static Rights denied(String why){return new Rights(false,false,false,why);}

    // Match only the selected columns of the ORIGINAL row. Neither its weight nor
    // the read-back occurrence identifies a physical state.
    private Mode originalMode(Key key,P p,Rule rule) {
        if(rule.states().isEmpty())return Mode.NORMAL;
        var cache=originalModes.computeIfAbsent(key,ignored->new HashMap<>());
        Mode mode=cache.get(p);
        if(mode!=null)return mode;
        require(classified<2_000_000,"固定状态映射超限，请缩小范围");
        var values=job.original().at(p).state().values();
        var row=new HashMap<String,String>();
        for(String col:key.columns()) {
            String value=values.get(col);
            if(value==null)return Mode.EXCLUDED;
            row.put(col,value);
        }
        mode=rule.mode(row);
        cache.put(p,mode);
        classified++;
        return mode;
    }

    public Rights rights(Query q,P p,Site original,Site previous,int index) {
        var r=rule(q);
        if(!original.valid())return denied(original.reason());
        if(!previous.valid())return denied(previous.reason());
        if(!original.equals(job.original().at(p)) ||
           !original.state().block().equals(previous.state().block()))return denied("WORLD");
        if(!original.target()&&!job.base().edge())return denied("B_EDGE");
        if(index<0||index>=q.key().rows().size())return denied("OMITTED");
        Mode mode=originalMode(q.key(),p,r);
        if(mode==Mode.EXCLUDED)return denied("B_EXCLUDED");
        var row=q.key().rows().get(index);
        if(r.mode(row.values())==Mode.EXCLUDED)return denied("B_EXCLUDED");
        String why=!original.writable()||!previous.writable()?"B_EDGE":
            anchors.contains(p)?"B_ANCHOR":mode==Mode.FIXED?"B_FIXED":"";
        return new Rights(true,why.isEmpty(),row.w()>0,why);
    }

    // Eligibility before the draw. Fixed values may still be outputs elsewhere.
    public boolean candidate(Query q,int index) {
        var r=rule(q);
        if(index<0||index>=q.key().rows().size())return false;
        var row=q.key().rows().get(index);
        return row.w()>0 && r.mode(row.values())!=Mode.EXCLUDED;
    }

    private Pick reject(Pick pick,String reason) {
        rejected.merge(reason,1L,Long::sum);
        return new Pick(pick.continuous(),-1,reason);
    }
    Map<String,Long> counts(){return Map.copyOf(rejected);}

    // Once per solved center/key/round. Never redraw or search farther away.
    public Pick finish(Query q,Pick pick) {
        var center=q.center();
        var access=rights(q,center,job.original().at(center),q.frame().previous().at(center),q.current());
        if(!access.write())return reject(pick,access.reason());
        if(!pick.selected())return reject(pick,pick.reason().isEmpty()?"ILLEGAL":pick.reason());
        int i=pick.index();
        if(i>=q.key().rows().size()||!Double.isFinite(pick.continuous()))return reject(pick,"ILLEGAL");
        if(!candidate(q,i))return reject(pick,q.key().rows().get(i).w()==0?"ZERO":"B_EXCLUDED");
        boolean allowed=switch(q.key().direction()) {
            case BOTH -> true;
            case UP -> i>=q.current();
            case DOWN -> i<=q.current();
        };
        return allowed?pick:reject(pick,"B_DIRECTION");
    }
}
