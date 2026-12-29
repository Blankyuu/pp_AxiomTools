package niuma.axiom;

import java.util.*;
import java.util.function.*;
import net.minecraft.class_2680;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.ParallelApi.*;

/** First native read survives brush growth and every Jacobi pass. Membership is
 * independent of the changing brush, and includes empty/denied/unknown sites. */
final class NatReadSet implements SmoothStroke.Access {
    record Cell(class_2680 raw, boolean member, boolean mask, boolean data) {}
    final Thread client=Thread.currentThread();
    final Selection selection;
    final long count;
    final boolean terrain;
    final Supplier<SmoothStroke.Access> acquire;
    final SmoothStroke.Access live;
    final Map<P,Cell> cells=new LinkedHashMap<>();
    final SmoothSettings s;
    final NatFRegistry registry;
    final Map<class_2680,State> serialized=new IdentityHashMap<>();
    final Map<P,State> vertical=new LinkedHashMap<>();
    long work;
    boolean warned;

    NatReadSet(SmoothSettings frozen,Selection selection,Supplier<SmoothStroke.Access> acquire) {
        this.selection=selection;
        this.count=selection.size();
        this.acquire=acquire;
        this.live=acquire.get();
        s=frozen;
        terrain=NatModifiers.of(s.options.get(Slot.B)).vertical();
        registry=new NatFRegistry(frozen);
    }
    void client() {
        if(client!=Thread.currentThread())throw new IllegalStateException("请在客户端线程操作");
    }
    void charge(long n) {
        require(n>=0,"工作量无效");
        NatLimit.check(n<=SmoothStroke.MAX_WORK-work,"累计工作超过 2 亿次，请缩小范围");
        work+=n;
    }
    boolean sameSize() {client();return selection.size()==count;}
    Cell capture(P p,SmoothStroke.Access access) {
        client();
        var raw=access.state(p);
        boolean member=count==0||selection.contains(p);
        // Never evaluate the native mask or access a block entity on missing chunks.
        boolean mask=raw!=null&&access.mask(p);
        boolean data=raw!=null&&(terrain||!raw.method_26215())&&(raw.method_31709()||access.protectedData(p,raw));
        return new Cell(raw,member,mask,data);
    }
    Cell cell(P p) {
        client();
        var hit=cells.get(p);
        if(hit!=null)return hit;
        NatLimit.check(cells.size()<SmoothStroke.MAX_READS,"快照超过 60 万格，请缩小范围");
        hit=capture(p,live);
        cells.put(p,hit);
        return hit;
    }
    Site site(P p,boolean target) {
        Cell c=cell(p);
        var raw=c.raw();
        if(raw==null)return new Site(null,target,false,"UNLOADED");
        if(!c.mask() || target&&!c.member())return new Site(null,target,false,"MASK");
        if(raw.method_26215())return new Site(null,target,true,"TYPE");
        if(c.data())return new Site(null,target,false,"DATA");
        if(!registry.admit(raw.method_26204()))return new Site(null,target,false,"TYPE");
        return new Site(serialized.computeIfAbsent(raw,registry::read),target,false,"");
    }
    public class_2680 state(P p){return cell(p).raw();}
    public boolean mask(P p){return cell(p).mask();}
    public boolean protectedData(P p,class_2680 state){
        var c=cell(p);
        return c.data()||state.method_31709()||(!state.equals(c.raw())&&live.protectedData(p,state));
    }
    public boolean stable(P p,class_2680 candidate,Function<P,class_2680> read){
        client();
        return live.stable(p,candidate,read);
    }
    class_2680 resolve(P p,State desired) {
        var source=state(p);
        if(source!=null&&desired.equals(vertical.get(p))){
            if(desired.equals(NatVertical.AIR))return !source.method_26215()&&registry.admit(source.method_26204())?
                net.minecraft.class_2246.field_10124.method_9564():null;
            if(!source.method_26215())return null;
            var block=registry.block(desired.block());
            if(block==null)return null;
            var added=registry.apply(block.method_9564(),desired.values()).orElse(null);
            return added!=null&&registry.read(added).equals(desired)?added:null;
        }
        if(source==null||source.method_26215()||registry.block(desired.block())!=source.method_26204())return null;
        var before=serialized.computeIfAbsent(source,registry::read);
        if(!before.values().keySet().equals(desired.values().keySet()))return null;
        var allowed=registry.columns(desired.block());
        if(allowed==null)return null;
        for(var e:desired.values().entrySet())
            if(!allowed.contains(e.getKey())&&!before.values().get(e.getKey()).equals(e.getValue()))return null;
        var result=registry.apply(source,desired.values()).orElse(null);
        return result!=null&&registry.read(result).equals(desired)?result:null;
    }
    String reject(P p,State desired) {
        var origin=cell(p);
        if(!origin.mask()||!origin.member())return "MASK";
        var result=resolve(p,desired);
        if(result==null)return "COMBINATION";
        if(protectedData(p,result))return "DATA";
        if(!s.freeze&&!desired.equals(vertical.get(p))&&!stable(p,result,this::state))return "SHAPE";
        return "";
    }
}
