package niuma.axiom;

import java.util.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.SmoothSettings.*;
import static niuma.axiom.NatASettings.NatAConfig;

/** Pure P1 scan. Only immutable snapshot inputs and per-query scratch space. */
final class NatANeighborhood implements Neighborhood {
    // Prefixes of this table are the 6 face and 18 face/edge neighborhoods.
    private static final P[] DIRECTIONS = directions();
    private static P[] directions() {
        P[] result = new P[26];
        int i=0;
        for (int norm=1;norm<=3;norm++)
            for (int x=-1;x<=1;x++) for (int y=-1;y<=1;y++) for (int z=-1;z<=1;z++)
                if (x*x+y*y+z*z==norm) result[i++]=new P(x,y,z);
        return result;
    }

    static NatAConfig config(Job job) {
        return NatASettings.parse(job.options().get(Slot.A),job.base().radius());
    }

    public Step<List<Sample>> scan(Query q, Codec codec, Policy rules) {
        return new NatAScan(q,codec,rules,config(q.frame().job()));
    }

    private static double axis(Algorithm a, int radius, int delta) {
        if (a==Algorithm.Triangle) return radius+1-Math.abs(delta);
        // C(2r, r+delta), using symmetry so the bounded loop has at most 8 terms.
        double c=1;
        for (int k=1;k<=radius-Math.abs(delta);k++) c=c*(2*radius-k+1)/k;
        return c;
    }

    private static SmoothKernel.Tap tap(Params base, NatAConfig cfg, int x, int y, int z, int steps) {
        int d2=cfg.path() ? steps*steps : x*x+y*y+z*z;
        Algorithm a=base.algorithm();
        double sigma=a==Algorithm.Bilateral ? base.sigmaSpace() : base.sigma();
        double kernel=switch (a) {
            case Gaussian, Bilateral -> StrictMath.exp(-d2/(2*sigma*sigma));
            case Binomial, Triangle -> axis(a,cfg.x(),x)*axis(a,cfg.y(),y)*axis(a,cfg.z(),z);
            case Box, Median -> 1;
        };
        double coord=switch (base.offset()) {
            case OFF -> 1;
            case Y -> 1+base.k()*Math.max(0,y);
            case XYZ -> 1/(1+base.k()*d2);
        };
        // Kernels without a radial term keep their axis product and gain a path falloff.
        if (cfg.path() && a!=Algorithm.Gaussian && a!=Algorithm.Bilateral) kernel/=1+steps;
        return new SmoothKernel.Tap(x,y,z,kernel*coord);
    }

    private static final class NatAScan implements Step<List<Sample>> {
        private final Query q;
        private final Codec codec;
        private final Policy rules;
        private final NatAConfig cfg;
        private final Params base;
        private final Snapshot original;
        private final Read previous;
        private final int n, mid, sy, sz;
        // Only connected scans need the dense graph. Level 0 = unseen, 1 = root.
        private final int[] indices, level, queue;
        private final boolean[] edge;
        private int head, tail, direction, output;
        private List<Sample> samples = new ArrayList<>();
        private boolean done, closed;
        private String block;
        private int cursor=-1, centerIndex;
        private boolean omitCenter;
        private int index;
        private boolean border;

        NatAScan(Query q, Codec codec, Policy rules, NatAConfig cfg) {
            this.q=q;
            this.codec=codec;
            this.rules=rules;
            this.cfg=cfg;
            base=q.frame().job().base();
            original=q.frame().job().original();
            previous=q.frame().previous();
            n=cfg.volume();
            mid=n/2;
            sy=2*cfg.y()+1;
            sz=2*cfg.z()+1;
            indices=cfg.linked()?new int[n]:null;
            level=cfg.linked()?new int[n]:null;
            queue=cfg.linked()?new int[n]:null;
            edge=cfg.linked()?new boolean[n]:null;
        }

        private int x(int i) { return i/(sy*sz)-cfg.x(); }
        private int y(int i) { return i/sz%sy-cfg.y(); }
        private int z(int i) { return i%sz-cfg.z(); }

        private boolean inside(int x,int y,int z) {
            if (base.domain()==Domain.CUBE) return true;
            // Integer common denominator avoids rounding at the ellipsoid boundary.
            int a=Math.max(1,cfg.x()*cfg.x()), b=Math.max(1,cfg.y()*cfg.y()), c=Math.max(1,cfg.z()*cfg.z());
            return x*x*b*c + y*y*a*c + z*z*a*b <= a*b*c;
        }

        private static P shift(P p,int dx,int dy,int dz) {
            return new P(Math.addExact(p.x(),dx),Math.addExact(p.y(),dy),Math.addExact(p.z(),dz));
        }

        private void emit(int i,int value,int steps) {
            if (i==mid && (!base.center()||omitCenter)) return;
            int dx=x(i), dy=y(i), dz=z(i);
            samples.add(new Sample(shift(q.center(),dx,dy,dz),value,tap(base,cfg,dx,dy,dz,steps)));
        }

        // Check the center first even if it does not vote. Scan and emit in x/y/z order.
        private void beginCell() {
            int i=cursor<0 ? mid : cursor;
            if (cursor==mid) {
                if (!cfg.linked()) emit(mid,centerIndex,0);
                cursor++;
                return;
            }
            int dx=x(i), dy=y(i), dz=z(i);
            if (!inside(dx,dy,dz)) { cursor++; return; }
            P p=shift(q.center(),dx,dy,dz);
            Site orig=original.at(p);
            border=!orig.target();
            if (!orig.valid() || (border && (cursor<0 || !base.edge()))) { reject(); return; }
            Site now=previous.at(p);
            if (!now.valid() || now.target()!=orig.target() || (border && !orig.equals(now))
                    || !orig.state().block().equals(now.state().block())) {
                reject(); return;
            }
            String type=now.state().block();
            if (cursor<0) block=type;
            if ((!base.cross() || cfg.connect().equals("SAME")) && !type.equals(block)) { reject(); return; }
            Index encoded=codec.encode(q.key(),now.state());
            // A writable cross-type center can have no corresponding sample
            // in the reference domain. Only its mapped neighbours vote.
            if(cursor<0&&base.cross()&&!encoded.found()&&"OMITTED".equals(encoded.reason())){
                omitCenter=true;
                encoded=new Index(q.current(),"");
            }
            index=encoded.value();
            if (!encoded.found() || index>=q.key().rows().size() || (cursor<0 && index!=q.current())
                    || !rules.rights(q,p,orig,now,index).read()) { reject(); return; }
            accept();
        }

        private void reject() {
            if (cursor<0) done=true;
            else cursor++;
        }

        private void accept() {
            if (cfg.linked()) {
                int i=cursor<0 ? mid : cursor;
                indices[i]=index+1;
                edge[i]=border;
                if (cursor<0) {
                    level[mid]=1;
                    queue[tail++]=mid;
                }
            } else if (cursor<0) centerIndex=index;
            else emit(cursor,index,0);
            cursor++;
        }

        // Unit-cost BFS. Read-only edges may vote but never extend a route.
        private void visitEdge() {
            int from=queue[head];
            P d=DIRECTIONS[direction++];
            if (direction==cfg.adjacency()) { direction=0; head++; }
            if (Math.abs(x(from)+d.x())>cfg.x() || Math.abs(y(from)+d.y())>cfg.y()
                    || Math.abs(z(from)+d.z())>cfg.z()) return;
            int to=from+(d.x()*sy+d.y())*sz+d.z();
            if (indices[to]==0 || level[to]!=0) return;
            level[to]=level[from]+1;
            if (!edge[to]) queue[tail++]=to;
        }

        public boolean advance(Slice slice) {
            if (closed) throw new IllegalStateException("邻域扫描已关闭");
            try {
                while (!done) {
                    if (!slice.more()) return false;
                    if (cursor<n) {
                        if (cursor!=mid) slice.meter().charge(1);
                        beginCell();
                    } else if (head<tail) {
                        slice.meter().charge(1);
                        visitEdge();
                    } else if (cfg.linked() && output<n) {
                        slice.meter().charge(1);
                        if (level[output]!=0) emit(output,indices[output]-1,level[output]-1);
                        output++;
                    } else done=true;
                }
                slice.stop().check();
                return true;
            } catch (RuntimeException e) {
                close();
                throw e;
            }
        }

        public List<Sample> result() {
            if (closed || !done) throw new IllegalStateException("邻域结果尚不可用");
            return Collections.unmodifiableList(samples);
        }
        public void close() { closed=true; samples=null; }
    }
}
