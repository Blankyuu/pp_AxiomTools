package niuma.axiom;
import com.moulberry.axiom.tools.freehand.FreehandDraw;
import com.moulberry.axiom.UserAction;
public class SelectButton extends FreehandDraw {
 public String name(){return "控制点多选";}
 public String keybindId(){return "niuma_select";}
 public int defaultKeybind(){return 0;}
 public char iconChar(){return '\ue913';}
 public void displayImguiOptions(){imgui.moulberry92.ImGui.textWrapped("先在延迟图章、路径、建模、标尺或盒选工具中创建控制点，再点多选。");}
 public void render(com.moulberry.axiom.render.AxiomWorldRenderContext c){}
 public UserAction.ActionResult callAction(UserAction a,Object arg){return UserAction.ActionResult.NOT_HANDLED;}
}

