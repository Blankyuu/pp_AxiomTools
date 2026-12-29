package niuma.axiom;
import com.moulberry.axiom.tools.freehand.FreehandDraw;
import com.moulberry.axiom.UserAction;
public class BrushTool extends FreehandDraw {
 private Replace stroke;
 public Replace stroke(){return stroke;}
 @Override public void reset(){stroke=null;super.reset();}
 public String name(){return "批量替换";}
 public String keybindId(){return "niuma_replace";}
 public int defaultKeybind(){return 0;}
 public char iconChar(){return '\ue910';}
 public void displayImguiOptions(){Replace.panel();super.displayImguiOptions();}
 public UserAction.ActionResult callAction(UserAction a,Object arg){
   if(a==UserAction.RIGHT_MOUSE){
     // Axiom's world view is itself an ImGui window. EditorUI dispatches USE_TOOL
     // with WantCaptureMouse=true. Only accept presses over the actual world frame.
     if(!com.moulberry.axiom.editor.EditorUI.isMainFrameHovered())
       return UserAction.ActionResult.USED_STOP;
     var next=Replace.snapshot();
     if(next.empty())return UserAction.ActionResult.USED_STOP;
     // FreehandDraw calls reset() before starting the new path.
     var result=super.callAction(a,arg);
     stroke=next;
     return result;
   }
   return super.callAction(a,arg);
 }
}

