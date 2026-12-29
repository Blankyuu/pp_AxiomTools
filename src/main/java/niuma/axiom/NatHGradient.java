package niuma.axiom;

import com.moulberry.axiom.tools.Tool;
import java.util.*;
import java.util.function.IntPredicate;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatHSettings.*;

/** Stateless P1 entry. Bind a path once per preview so a long stroke never reparses its knots per cell. */
public final class NatHGradient implements Gradient {
    private final NatHGeometry bound;
    public NatHGradient(){bound=null;}
    NatHGradient(NatHGeometry geometry){bound=geometry;}
    public Tool create(GradientHost host){return new NatHTool(host);}
    public OptionalDouble map(GradientPath path,P point) {
        if (bound!=null && path==bound.path) return bound.map(point);
        if (path==null || path.settings().fields().isEmpty()) return OptionalDouble.empty();
        return new NatHGeometry(path).map(point);
    }

    static final class NatHGeometry {
        final GradientPath path;
        final Config config;
        final List<P> pts;
        final double[] arc;
        final int n;
        NatHGeometry(GradientPath path) {
            this.path=path;
            config=parse(path.settings());
            require(config.mode()!=Mode.OFF,"请先选择渐变方式");
            pts=path.controls();
            n=pts.size()-1;
            require(n>=1 && n<=LIMIT,"请设起点和终点，最多可分 32 段");
            require(n==1 || config.mode()==Mode.PATH,"只有路径模式可以插入空间控制点");
            arc=new double[n+1];
            for (int i=1;i<=n;i++) {
                double d=Math.sqrt(distance2(pts.get(i-1),pts.get(i)));
                require(d>0,"第 "+i+" 段长度为零，请重选控制点");
                arc[i]=arc[i-1]+d;
            }
            P a=pts.getFirst(),b=pts.getLast();
            require(!a.equals(b),"起点与终点重合，无法确定首尾");
            if (config.mode()==Mode.HEIGHT) require(a.y()!=b.y(),"高度差为零，请重选终点");
            if (config.mode()==Mode.RADIAL)
                require(a.x()!=b.x() || a.z()!=b.z(),"水平半径为零，请在 XZ 平面移动终点");
        }
        private static double square(double x){return x*x;}
        private static double flat2(P a,P b){
            return square((double)b.x()-a.x())+square((double)b.z()-a.z());
        }
        private static double distance2(P a,P b){return flat2(a,b)+square((double)b.y()-a.y());}
        private static double projection(P a,P b,P p){
            double x=(double)b.x()-a.x(), y=(double)b.y()-a.y(), z=(double)b.z()-a.z();
            return (x*((double)p.x()-a.x())+y*((double)p.y()-a.y())+z*((double)p.z()-a.z()))
                /(x*x+y*y+z*z);
        }
        // Exact user endpoints win. For all other points, equal distances keep the earlier segment.
        // Only the two outer end caps may be outside. Interior corners never create gaps.
        private double nearest(P p){
            if (p.equals(pts.getFirst())) return 0;
            if (p.equals(pts.getLast())) return 1;
            double best=Double.POSITIVE_INFINITY, at=0;
            for (int i=0;i<n;i++) {
                P a=pts.get(i),b=pts.get(i+1);
                double raw=projection(a,b,p), u=Math.clamp(raw,0,1);
                double d=square(((double)p.x()-a.x())-u*((double)b.x()-a.x()))
                        +square(((double)p.y()-a.y())-u*((double)b.y()-a.y()))
                        +square(((double)p.z()-a.z())-u*((double)b.z()-a.z()));
                if (i>0 && d>=best-8*Math.ulp(Math.max(1,best))) continue;
                best=d;
                if (i==0 && raw<0) at=-1;
                else if (i==n-1 && raw>1) at=2;
                else at=(u==1?arc[i+1]:arc[i]+u*(arc[i+1]-arc[i]))/arc[n];
            }
            return at;
        }
        private double interpolate(double u){
            var nodes=config.curve();
            for (int i=1;i<nodes.size();i++) {
                var a=nodes.get(i-1);
                var b=nodes.get(i);
                if (u==b.x()) return b.y();
                if (u<b.x()) return a.y()+(b.y()-a.y())*((u-a.x())/(b.x()-a.x()));
            }
            return nodes.getLast().y();
        }
        private double parameter(P p){
            P a=pts.getFirst(),b=pts.getLast();
            return switch(config.mode()){
                case RADIAL -> Math.sqrt(flat2(a,p)/flat2(a,b));
                case SPHERE -> Math.sqrt(distance2(a,p)/distance2(a,b));
                case HEIGHT -> ((double)p.y()-a.y())/((double)b.y()-a.y());
                case PATH -> nearest(p);
                default -> projection(a,b,p);
            };
        }
        OptionalDouble map(P p){
            if(p==null)return OptionalDouble.empty();
            return output(parameter(p));
        }
        private OptionalDouble output(double raw){
            if (config.clamp() && (raw<0 || raw>1)) return OptionalDouble.empty();
            double t=Math.clamp(raw,0,1);
            double out=switch(config.mode()) {
                case BOTH -> t<=config.peak()?t/config.peak():(1-t)/(1-config.peak());
                case CURVE -> interpolate(t);
                default -> t;
            };
            return OptionalDouble.of(Math.clamp(config.reverse()?1-out:out,0,1));
        }

        // Interpolate world height before reversal/curve mapping. Distance is
        // measured to the path, not to its first point, so the ramp stays intact.
        record Position(double value,double dy,double distance2,boolean fixed){}
        Position locate(P p,boolean offset){
            double t=parameter(p);
            var value=output(t);
            if(value.isEmpty())return null;
            if(t<0||t>1||p.equals(pts.getFirst())||p.equals(pts.getLast()))
                return new Position(value.getAsDouble(),0,0,true);
            if(!offset||config.mode()==Mode.HEIGHT)return new Position(value.getAsDouble(),0,0,false);
            int i=0;
            double u=t;
            if(n>1){
                double d=t*arc[n];
                while(i+1<n&&arc[i+1]<d)i++;
                u=Math.clamp((d-arc[i])/(arc[i+1]-arc[i]),0,1);
            }
            P a=pts.get(i),b=pts.get(i+1);
            double dy=((double)a.y()-p.y())+u*((double)b.y()-a.y());
            double dist=square(dy);
            // Equal radii stay symmetric around the centre.
            if(config.mode()!=Mode.RADIAL&&config.mode()!=Mode.SPHERE)
                dist+=square(((double)a.x()-p.x())+u*((double)b.x()-a.x()))
                    +square(((double)a.z()-p.z())+u*((double)b.z()-a.z()));
            return new Position(value.getAsDouble(),dy,dist,false);
        }
    }

    public Pick choose(Query q,double normalized,IntPredicate eligible,Draw random){
        var selection=new NatHPick(q,normalized,eligible,random);
        while (!selection.advance(new Slice(Long.MAX_VALUE,()->false,cost->{}))) { /* synchronous P1 */ }
        return selection.result();
    }

    /** Endpoint search can span a 65536-row rule. NatHPlan suspends even within that search. */
    static final class NatHPick implements Step<Pick> {
        private final Query q;
        private final double value;
        private final IntPredicate eligible;
        private final Draw draw;
        private int cursor;
        private Pick picked;
        NatHPick(Query q,double value,IntPredicate eligible,Draw draw) {
            this.q=q;this.value=value;this.eligible=eligible;this.draw=draw;
            cursor=value==1?q.key().rows().size()-1:0;
        }
        private Pick skip(double t,String why){return new Pick(t,-1,why);}
        public boolean advance(Slice slice){
            if (!slice.more()) return false;
            var key=q.key();
            var rows=key.rows();
            int n=rows.size();
            if (picked!=null) return true;
            var job=q.frame().job();
            var site=job.original().at(q.center());
            if (!site.writable()) picked=skip(0,site.valid()?"H_READ_ONLY":site.reason());
            else if (q.current()<0 || q.current()>=n) picked=skip(0,"OMITTED");
            else if (!(value>=0 && value<=1)) picked=skip(0,"H_OUTSIDE");
            else if (key.ring()) picked=skip(0,"H_RING");
            if (picked!=null) return true;
            double t=value*(n-1);
            if (value==0 || value==1) {
                int step=value==0?1:-1;
                while (cursor>=0 && cursor<n) {
                    if (!slice.more()) return false;
                    slice.meter().charge(1);
                    int i=cursor;
                    cursor+=step;
                    if (rows.get(i).w()>0 && eligible.test(i)) {
                        picked=new Pick(i,i,"");
                        return true;
                    }
                }
                picked=skip(t,"H_NO_ENDPOINT");
                return true;
            }
            slice.meter().charge(2);
            // Keep omitted/zero-weight slots in the scale. Snap only round-off at exact integer stops.
            double integer=Math.rint(t);
            if (Math.abs(t-integer)<=8*Math.ulp((double)n)) t=integer;
            double jitter=job.base().jitter();
            require(jitter>=0 && jitter<=65536 && draw.jitter()>=0 && draw.jitter()<1
                    && draw.choice()>=0 && draw.choice()<1,"渐变随机输入无效");
            t=Math.clamp(t+jitter*(2*draw.jitter()-1),0,n-1);
            if (key.bool()) {
                int i=t>=key.threshold()?1:0;
                picked=eligible.test(i)?new Pick(t,i,""):skip(t,"ILLEGAL");
            } else {
                int l=(int)Math.floor(t),h=(int)Math.ceil(t);
                double a=eligible.test(l)?rows.get(l).w():0;
                double b=l==h?a:eligible.test(h)?rows.get(h).w():0;
                if (a==0 && b==0) picked=skip(t,rows.get(l).w()==0 && rows.get(h).w()==0?"ZERO":"ILLEGAL");
                else {
                    int i=a==0?h:b==0 || l==h?l:draw.choice()<SmoothKernel.probabilityUpper(t,a,b)?h:l;
                    picked=new Pick(t,i,"");
                }
            }
            return true;
        }
        public Pick result(){
            if (picked==null) throw new IllegalStateException("候选尚未计算完毕");
            return picked;
        }
    }
}
