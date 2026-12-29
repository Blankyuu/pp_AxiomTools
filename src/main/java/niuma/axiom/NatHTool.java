package niuma.axiom;

import com.moulberry.axiom.*;
import com.moulberry.axiom.capabilities.Capability;
import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.render.*;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.restrictions.AxiomPermission;
import com.moulberry.axiom.tools.Tool;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.*;
import static com.moulberry.axiom.UserAction.ActionResult.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;

/** Client-side factory product. No ToolManager changes, packet sends or history pushes in H. */
final class NatHTool implements Tool,LocalUi,SettingsPart,NatHSession.View {
    static final String ID="niuma_state_gradient";
    private final GradientHost host;
    private final NatHSession session;
    private final NatHPanel panel;
    private NatHGuide guide;
    private ChunkedBlockRegion region;
    private final Map<P,class_2680> staged=new LinkedHashMap<>();
    private Iterator<Map.Entry<P,class_2680>> restoring;
    private boolean acquired;
    private Stamp retry;
    private final StateSmoothTool painter=new StateSmoothTool();
    private boolean painting(){return painter.active!=null;}
    public boolean initiateAdjustment(){return !painting()&&!session.busy()&&!panel.editing()&&painter.initiateAdjustment();}
    public class_241 renderAdjustment(float dx,float dy,class_241 p){return painter.renderAdjustment(dx,dy,p);}

    NatHTool(GradientHost host){
        this.host=Objects.requireNonNull(host);
        session=new NatHSession(host,this);
        painter.owner=this;
        panel=new NatHPanel(session,painter.panel.brush);
        session.load(NatHSettings.defaults(NatHSettings.Mode.LINE).fragment());
    }
    public String name(){return "状态渐变";}
    public String keybindId(){return ID;}
    public int defaultKeybind(){return 0;}
    public char iconChar(){return '\ue926';}
    public EnumSet<AxiomPermission> requiredPermissions(){
        return EnumSet.of(AxiomPermission.TOOL_SMOOTH,AxiomPermission.BUILD_SECTION);
    }
    private void permissions(){
        require(AxiomClient.hasPermissions(requiredPermissions()),"缺少平滑或区段编辑权限");
        require(Capability.NO_UPDATES.allowedByServer(),"服务器未允许冻结更新，请检查权限");
    }
    public Fragment save(){return session.save();}
    public void validate(Fragment f){session.validate(f);}
    public void load(Fragment f){
        if(painting())return;validate(f);session.load(f);panel.dismiss();retry=null;
    }
    public void writeSettings(class_2487 tag){
        try {panel.validateSeed();NatHPresets.write(tag,session.base,save());}
        catch (RuntimeException e) {panel.warn(e);}
    }
    public void loadSettings(class_2487 tag){
        if(painting())return;
        try {
            if (tag.method_10545(NatHPresets.DATA)) panel.install(NatHPresets.read(tag));
            else panel.install(new NatHPresets.Loaded(NatHSession.defaultsForBrush(),NatHSettings.defaults(NatHSettings.Mode.LINE).fragment()));
            retry=null;
        } catch (RuntimeException e) {panel.warn(e);}
    }
    public void reset(){painter.reset();retry=null;session.reset();panel.dismiss();}
    public void toolDeselected(){reset();}
    public void afterBlockBufferUndo(){reset();}
    public void afterBlockBufferRedo(){reset();}
    public String listenForEsc(){return session.hasDraft() || retry!=null || panel.editing()?"取消状态渐变":null;}
    public String listenForEnter(){return null;}
    public boolean input(Input e){
        if (e==null) return false;
        if (e.event()==Event.CANCEL || e.event()==Event.CLEAR || e.event()==Event.WORLD_CHANGE || e.event()==Event.DESELECT) {
            boolean had=listenForEsc()!=null;
            reset();return had;
        }
        return !panel.editing() && session.input(e);
    }
    public void render(Fragment f,Consumer<Fragment> propose,Consumer<String> warn){
        panel.render(f,propose,warn);
    }
    public void displayImguiOptions(){
        if(painting()){imgui.moulberry92.ImGui.textWrapped(painter.active.limitNote()+"右键拖动绘制 · 松开提交 · Esc 取消");return;}
        if (session.busy()) {
            try {
                permissions();session.watch();
                if (host instanceof NatHost live) live.controls(session::redraw,s->session.message=s);
            } catch (RuntimeException ex) {session.fail(ex);}
        }
        render(save(),session::load,s->session.message=s);
    }
    private boolean viewport(){
        return EditorUI.isMainFrameHovered() && !panel.editing()
            && !imgui.moulberry92.ImGui.isPopupOpen("",imgui.moulberry92.flag.ImGuiPopupFlags.AnyPopupId)
            && !imgui.moulberry92.ImGui.isAnyItemActive();
    }
    private boolean press(Stamp stamp,boolean allowRetry){
        var hit=Tool.raycastBlock();
        if (hit==null) {
            if (allowRetry) retry=stamp;
            else session.message="请对准已有方块取点";
            return allowRetry;
        }
        var p=hit.getBlockPos();
        var pick=session.picking();
        if(pick!=NatHSession.Target.NONE){
            if(!input(new Input(Event.PRESS,stamp,new P(p.method_10263(),p.method_10264(),p.method_10260()),true,false)))return false;
            if(pick!=NatHSession.Target.END||session.picking()!=NatHSession.Target.NONE)return true;
        }
        try{
            panel.validateSeed();
            var path=session.path();
            new NatHGradient.NatHGeometry(path);
            session.base.freeze=true;
            painter.panel.s=session.base;
            painter.gradient=path;
            painter.beginAt(p);
            if(!painting())session.finishPaint(painter.panel.status);
        }catch(RuntimeException ex){
            session.arm(NatHSession.Target.END);panel.warn(ex);
        }
        return true;
    }
    public UserAction.ActionResult callAction(UserAction action,Object arg){
        if(action==UserAction.ESCAPE&&listenForEsc()!=null){
            if(!panel.cancelEditor()){session.lock=0;reset();}
            return USED_STOP;
        }
        if(action!=UserAction.RIGHT_MOUSE||!viewport())return NOT_HANDLED;
        if(painting())return USED_STOP;
        try{
            retry=null;session.watch();
            if(!session.busy()&&session.config().mode()!=NatHSettings.Mode.OFF){
                permissions();return press(host.current(),true)?USED_STOP:NOT_HANDLED;
            }
        }catch(RuntimeException e){session.fail(e);}
        return NOT_HANDLED;
    }

    static class_2680 model(State state,SmoothSettings frozen){
        var block=frozen.catalog.blocks.get(state.block());
        require(block!=null,"渐变预览包含未知方块");
        var out=block.method_9564();
        var props=out.method_11656().keySet();
        require(props.size()==state.values().size(),"预览属性数量不符");
        for (var prop:props) {
            String raw=state.values().get(prop.method_11899());
            require(raw!=null,"预览缺少属性");
            var v=prop.method_11900(raw).orElseThrow(()->new IllegalArgumentException("预览属性值非法"));
            if (!v.equals(out.method_11656().get(prop))) out=(class_2680)out.method_11657(prop,v);
        }
        require(out.method_26204()==block && !out.method_26215() && !out.method_31709(),"预览类型或实体不安全");
        for (var e:out.method_11656().entrySet())
            require(e.getKey().method_11901(e.getValue()).equals(state.values().get(e.getKey().method_11899())),
                    "预览状态还原不一致");
        return out;
    }
    public void stage(P p,State state,SmoothSettings frozen){
        class_2680 block=host instanceof NatHost live?live.row(p,state):model(state,frozen);
        if (region==null) region=new ChunkedBlockRegion();
        require(staged.putIfAbsent(p,block)==null,"渐变模型位置重复");
        region.addBlock(p.x(),p.y(),p.z(),block);
    }
    private boolean visibility(boolean model,long deadline) {
        if (!model) {
            restoring=null;
            if (acquired) {acquired=false;ChunkRenderOverrider.release(ID);}
            return true;
        }
        if (!acquired) {
            ChunkRenderOverrider.acquire(ID);acquired=true;
            restoring=staged.entrySet().iterator();
        }
        if (restoring==null) return true;
        Slice slice=session.displaySlice(deadline);
        while (restoring.hasNext()) {
            if (!slice.more()) return false;
            slice.meter().charge(1);
            var entry=restoring.next();
            var p=entry.getKey();
            ChunkRenderOverrider.setBlock(p.x(),p.y(),p.z(),entry.getValue());
        }
        restoring=null;
        return true;
    }
    public void clear(){
        try {if (region!=null) region.clear();}
        finally {
            region=null;staged.clear();visibility(false,0);
        }
    }
    public void render(AxiomWorldRenderContext ctx){
        try {
            if (Tool.cancelUsing()) {reset();return;}
            if (retry!=null) {
                Stamp stamp=retry;retry=null;
                if (Tool.isMouseDown(1)&&viewport() && stamp.equals(host.current()) && !session.busy()) {
                    permissions();press(stamp,true);
                }
            }
            session.watch();
            if(painting()&&!session.hasDraft()){reset();return;}
            if (session.hasDraft()) permissions();
            if(!painting())com.moulberry.axiom.clipboard.Selection.render(ctx,true);
            if (session.config().mode()!=NatHSettings.Mode.OFF) {
                var hit=EditorUI.isMainFrameHovered()&&!panel.editing()?Tool.raycastBlock():null;
                if (!session.busy()&&session.picking()!=NatHSession.Target.NONE&&hit!=null)
                    Tool.renderRaycastOverlay(ctx,hit);
                if(session.hasDraft()){
                    if(guide==null)guide=new NatHGuide();
                    guide.render(ctx,session,hit);
                }
            }
            if(painting()){
                painter.render(ctx);
                if(!painting())session.finishPaint(painter.panel.status);
                return;
            }
            if(!session.busy()&&session.config().mode()!=NatHSettings.Mode.OFF&&viewport()){
                var hover=Tool.raycastBlock();
                if(hover!=null)painter.panel.brush.renderPreview(ctx,class_243.method_24954(hover.getBlockPos()),3);
            }
            long deadline=System.nanoTime()+3_000_000L;
            session.frameWhen(deadline,c->{
                require(region!=null && region.count()==c.changed().size(),"模型数量与预览不符");
                if (host instanceof NatHost live) {
                    if (!visibility(live.overlay().nativeModel(),deadline)) return false;
                    var ray=EditorUI.isMainFrameHovered() && !panel.editing() ? Tool.raycastBlock() : null;
                    var pos=ray==null?null:ray.getBlockPos();
                    return live.draw(ctx,region,c,pos==null?null:new P(pos.method_10263(),pos.method_10264(),pos.method_10260()));
                }
                if (!visibility(true,deadline)) return false;
                region.render(ctx,class_243.field_1353,.8f,.18f);
                return true;
            });
        } catch (RuntimeException e) {painter.reset();session.fail(e);}
    }
}
