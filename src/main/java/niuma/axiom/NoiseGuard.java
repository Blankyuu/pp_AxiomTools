package niuma.axiom;
public final class NoiseGuard {
 private static final StackWalker WALK=StackWalker.getInstance();
 public static boolean preview(){return WALK.walk(s->s.limit(7).anyMatch(f->f.getClassName().equals("com.moulberry.axiom.tools.noise_painter.NoiseState")&&f.getMethodName().equals("displayImguiOptions")));}
}
