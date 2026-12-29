package niuma.axiom;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.renderable.RenderableLine;
import com.moulberry.axiom.utils.ProjectedText;
import java.util.*;
import net.minecraft.class_243;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatHSession.Target;

/** View only. No session mutation, history entries, block updates or custom GL calls. */
final class NatHGuide {
    private final ArrayList<RenderableLine> segments=new ArrayList<>();
    private final RenderableLine cursor=new RenderableLine();
    private static class_243 center(P p){return class_243.method_24953(p.pos());}
    private static void text(AxiomWorldRenderContext frame,class_243 a,class_243 b,String label){
        var p=a.method_35590(b,.5);
        ProjectedText.renderProjectedText(label,frame.poseStack(),frame.projection(),
            (float)(p.field_1352-frame.x()),(float)(p.field_1351-frame.y()),(float)(p.field_1350-frame.z()));
    }
    private static double distance(class_243 a,class_243 b){
        double x=b.field_1352-a.field_1352,y=b.field_1351-a.field_1351,z=b.field_1350-a.field_1350;
        return Math.sqrt(x*x+y*y+z*z);
    }
    private void segment(AxiomWorldRenderContext frame,int i,class_243 a,class_243 b,boolean measure){
        double length=distance(a,b);
        if(length<1e-7)return;
        while(segments.size()<=i)segments.add(new RenderableLine());
        segments.get(i).render(frame,a,b,0xff8888ff);
        if(measure)text(frame,a,b,String.format(Locale.ROOT,"%.2f",length));
    }
    void render(AxiomWorldRenderContext frame,NatHSession s,RayCaster.RaycastResult hit){
        if(s.config().mode()==NatHSettings.Mode.OFF)return;
        var a=s.position(Target.START);
        var b=s.position(Target.END);
        var target=s.picking();
        if(a==null && b==null)return;
        var points=new ArrayList<class_243>();
        if(target==Target.START && hit!=null)points.add(hit.worldPos());
        else if(a!=null)points.add(center(a));
        for(var node:s.nodes())points.add(center(node));
        if(target==Target.NODE && hit!=null)points.add(hit.worldPos());
        if(target==Target.END && hit!=null)points.add(hit.worldPos());
        else if(b!=null)points.add(center(b));
        boolean fixed=a!=null && b!=null && target==Target.NONE;
        for(int i=1;i<points.size();i++)
            segment(frame,i-1,points.get(i-1),points.get(i),!fixed && (i==points.size()-1 || i==1 && target==Target.START));
        if(!fixed||hit==null||a.equals(b))return;
        var start=center(a);
        var end=hit.worldPos();
        if(distance(start,end)<1e-7)return;
        var pos=hit.getBlockPos();
        var p=new P(pos.method_10263(),pos.method_10264(),pos.method_10260());
        OptionalDouble t;
        try { t=new NatHGradient().map(s.path(),p); }
        catch(IllegalArgumentException incomplete){return;} // e.g. two equal heights before re-picking
        cursor.render(frame,start,end,0xff00dd00);
        text(frame,start,end,t.isPresent()?Math.round(100*t.getAsDouble())+"%":"范围外");
    }
}
