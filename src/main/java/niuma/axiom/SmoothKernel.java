package niuma.axiom;

import java.util.*;
import static niuma.axiom.SmoothSettings.*;

/** Per-stroke, fixed iteration order. Coordinate weights are independent of output weights. */
final class SmoothKernel {
 record Tap(int x,int y,int z,double weight){}
 final SmoothSettings s;
 final Tap[] taps;
 private final double[] range;
 SmoothKernel(SmoothSettings s){
  this.s=s;
  var offsets=new ArrayList<Tap>();int r=s.radius;
  double sigma=s.algorithm==Algorithm.Bilateral?s.sigmaSpace:s.sigma;
  double[] axis=new double[2*r+1];
  for(int i=0;i<=2*r;i++){
   axis[i]=switch(s.algorithm){
    case Binomial -> i==0?1:axis[i-1]*(2*r-i+1)/i;
    case Triangle -> r+1-Math.abs(i-r);
    default -> 1;
   };
  }
  for(int x=-r;x<=r;x++)for(int y=-r;y<=r;y++)for(int z=-r;z<=r;z++){
   int d=x*x+y*y+z*z;
   if((d==0&&!s.center)||(s.domain==Domain.SPHERE&&d>r*r))continue;
   double k=switch(s.algorithm){
    case Gaussian,Bilateral -> StrictMath.exp(-d/(2*sigma*sigma));
    case Binomial,Triangle -> axis[x+r]*axis[y+r]*axis[z+r];
    case Box,Median -> 1;
   };
   double coord=switch(s.offset){
    case OFF -> 1; case Y -> 1+s.k*Math.max(0,y); case XYZ -> 1/(1+s.k*d);
   };
   offsets.add(new Tap(x,y,z,k*coord));
  }
  taps=offsets.toArray(Tap[]::new);
  range=new double[s.algorithm==Algorithm.Bilateral?s.rules.values().stream().mapToInt(a->a.items.size()).max().orElse(0):0];
  for(int i=0;i<range.length;i++)range[i]=StrictMath.exp(-(double)i*i/(2*s.sigmaIndex*s.sigmaIndex));
 }
 final class Accumulator {
  int original;double h,total,sum;
  boolean neighbor,layerSurface;
  // Repeated indices (including fractional Y shifts) share a bucket, with sorted accumulation.
  final TreeMap<Double,Double> histogram=s.algorithm==Algorithm.Median?new TreeMap<>():null;
  void start(int ip,Rule rule,Spec spec){
   original=ip;h=s.shift(rule);
   layerSurface=h!=0;
   total=sum=0;neighbor=false;if(histogram!=null)histogram.clear();
  }
  void add(Tap t,int iq){
   // Translate into the center's local coordinate system BEFORE averaging.
   // The signed result may lie outside the palette. Only continuous() clamps it.
   double j=iq+h*t.y();
   double w=t.weight();
   if(range.length>0){
    // On layered surfaces the range filter compares surface elevations as well.
    // Other properties retain the original raw-index bilateral distance.
    double delta=Math.abs((layerSurface?j:iq)-original);
    if(delta<range.length&&delta==(int)delta)w*=range[(int)delta];
    else w*=StrictMath.exp(-delta*delta/(2*s.sigmaIndex*s.sigmaIndex));
   }
   if(w<=0)return;
   if(t.x()!=0||t.y()!=0||t.z()!=0)neighbor=true;
   total+=w;
   if(histogram==null)sum+=w*j;else histogram.merge(j,w,Double::sum);
  }
  double target(){
   if(!neighbor||total<=0)return original;
   if(histogram==null)return sum/total;
   double partial=0;
   for(var e:histogram.entrySet()){
    partial+=e.getValue();if(partial>=total*.5)return e.getKey();
   }
   return histogram.lastKey();
  }
  double continuous(int length,double u){
   if(s.mix==0||!neighbor)return original;
   double mixed=(1-s.mix)*original+s.mix*target();
   return Math.clamp(mixed+s.jitter*(2*u-1),0,length-1);
  }
 }
 static double probabilityUpper(double t,double lower,double upper){
  double f=t-Math.floor(t),l=(1-f)*lower,h=f*upper;
  return l+h==0?Double.NaN:h/(l+h);
 }
 // -1: no legal adjacent value. -2: legal candidates exist but all have weight zero.
 static int choose(Rule rule,boolean bool,Comparable[] legal,double t,double u){
  if(bool)return t>=rule.threshold?1:0;
  int l=(int)Math.floor(t),h=(int)Math.ceil(t);
  if(legal[l]==null&&legal[h]==null)return -1;
  double wl=legal[l]==null?0:rule.items.get(l).w();
  if(l==h)return wl>0?l:-2;
  double wh=legal[h]==null?0:rule.items.get(h).w();
  if(wl==0&&wh==0)return -2;
  return u<probabilityUpper(t,wl,wh)?h:l;
 }
 private static long mix(long n){
  n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
  n=(n^(n>>>27))*0x94d049bb133111ebL;
  return n^(n>>>31);
 }
 static long salt(long seed,String... parts){
  for(String p:parts){seed=mix(seed+p.length());for(int i=0;i<p.length();i++)seed=mix(seed+p.charAt(i));}
  return seed;
 }
 static double random(long salt,int x,int y,int z,long channel){
  return (mix(mix(mix(mix(salt+x)+y)+z)^channel)>>>11)*0x1.0p-53;
 }
}
