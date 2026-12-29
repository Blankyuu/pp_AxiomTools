package niuma.axiom;
import com.moulberry.axiom.gizmo.Gizmo;
import com.moulberry.axiom.tools.stamp.IntermediatePlacement;
import java.util.*;
public interface PointSource {
 void nat$collect(Map<Gizmo,IntermediatePlacement> points);
 void nat$dirty();
}
