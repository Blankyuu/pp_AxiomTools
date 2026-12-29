package niuma.axiom;

import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.ParallelApi.*;

/** The smooth direction and block modifiers have no world positions or editing state. */
final class NatBPanel {
    private NatBPanel(){}
    static void render(NatOptions owner,SmoothSettings s){
        var before=NatModifiers.of(s.options.get(Slot.B));
        var d=before.direction();
        if(NatOptionsUi.choice("双向",d==Direction.BOTH))d=Direction.BOTH;
        NatOptionsUi.next(15);
        if(NatOptionsUi.choice("仅增加",d==Direction.UP))d=Direction.UP;
        NatOptionsUi.next(15);
        if(NatOptionsUi.choice("仅减少",d==Direction.DOWN))d=Direction.DOWN;
        NatOptionsUi.help("方向按列表索引升降判断。反转列表会改变增减的实际含义。");
        NatOptionsUi.header("修饰符","修饰符");
        boolean add=d!=Direction.DOWN&&before.add(),remove=d!=Direction.UP&&before.remove();
        beginDisabled(d==Direction.DOWN);
        try{if(NatOptionsUi.option("增加方块",add))add=!add;}finally{endDisabled();}
        NatOptionsUi.next(15);
        beginDisabled(d==Direction.UP);
        try{if(NatOptionsUi.option("减少方块",remove))remove=!remove;}finally{endDisabled();}
        NatOptionsUi.help("索引超过末项时在上方空位增加一格。低于 0 时移除本格并平滑下方兼容目标。每列至多一次，保留选区和蒙版限制。");
        var next=new NatModifiers(d,add,remove);
        if(!before.equals(next))owner.apply(s,next.save());
    }
}
