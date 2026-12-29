package niuma.axiom;

import com.moulberry.axiom.AxiomClient;
import com.moulberry.axiom.capabilities.Capability;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.mask.MaskManager;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.restrictions.AxiomPermission;
import com.moulberry.axiom.tools.Tool;
import com.moulberry.axiom.tools.ToolManager;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.function.*;
import net.minecraft.class_2680;
import net.minecraft.class_310;
import net.minecraft.class_638;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;

/** A single client tool instance, one live request and one owned display. */
public final class NatHost implements GradientHost {
    private final Thread owner=Thread.currentThread();
    private final NatGLayer layer=new NatGLayer();
    private final NatHTool tool;
    private WeakReference<class_638> level=new WeakReference<>(null);
    private WeakReference<SelectionBuffer> selection=new WeakReference<>(null);
    private long count,worldId,toolId,maskId,selectionId,requestId;
    private boolean selected,freeze,lua;
    private String script;
    private int[] modes;
    private Stamp live;
    private NatSession active;
    private Changes displayed;
    private ChunkedBlockRegion region;

    private NatHost() {tool=(NatHTool)new NatHGradient().create(this);}
    public static Tool gradient(){return new NatHost().tool;}

    private void client() {require(owner==Thread.currentThread(),"只允许在客户端线程操作状态渐变");}
    private boolean allowed() {
        return selected && level.get()!=null && AxiomClient.hasPermissions(tool.requiredPermissions())
            && (!freeze || Capability.NO_UPDATES.allowedByServer() &&
                AxiomClient.hasPermissions(EnumSet.of(AxiomPermission.NO_UPDATES,AxiomPermission.BUILD_PLACE)));
    }

    // In-place changes have no public atomic revision. These cheap checks invalidate
    // early. The full membership and both mask results are compared again at commit.
    public Stamp current() {
        client();
        var now=class_310.method_1551().field_1687;
        boolean on=ToolManager.getCurrentTool()==tool;
        var buffer=Objects.requireNonNull(com.moulberry.axiom.clipboard.Selection.getSelectionBuffer());
        long size=buffer.isEmpty()?0:buffer.size();
        if (level.get()!=now) {level=new WeakReference<>(now);worldId++;live=null;}
        if (selected!=on) {selected=on;toolId++;live=null;}
        if (buffer!=selection.get() || size!=count) {
            selection=new WeakReference<>(buffer);count=size;selectionId++;live=null;
        }
        if (!Arrays.equals(modes,MaskManager.mode) || lua!=MaskManager.useLuaScript
                || !Objects.equals(script,MaskManager.luaScript)) {
            modes=MaskManager.mode==null?null:MaskManager.mode.clone();
            lua=MaskManager.useLuaScript;script=MaskManager.luaScript;maskId++;live=null;
        }
        if (live==null) {
            String dimension=now==null?"":now.method_27983().method_29177().toString();
            live=new Stamp(dimension,worldId,toolId,requestId,maskId,selectionId,requestId);
        }
        return live;
    }

    Predicate<P> begin(boolean freeze) {
        client();
        require(active==null,"请先完成或取消当前预览");
        this.freeze=freeze;
        live=null;requestId++;current();
        require(allowed(),"世界、工具或更新权限无效，请检查后重试");
        var borrowed=NatDSelection.current();
        long n=borrowed.size();
        return p->n==0 || borrowed.contains(p);
    }

    private boolean valid(Stamp stamp) {return stamp.equals(current()) && allowed();}
    public Stop stop(Stamp expected) {return ()->!valid(expected);}
    public Step<Changes> preview(Stamp stamp,List<P> targets,GradientPath path,SmoothSettings frozen,
                                 Gradient mapper,Consumer<Progress> progress) {
        require(valid(stamp) && active==null && frozen.freeze==freeze,"渐变预览已失效");
        active=new NatSession(stamp,targets,frozen,path,mapper,progress,()->valid(stamp),this::submit);
        return active;
    }

    class_2680 row(P p,State value) {
        client();
        require(active!=null && value.equals(active.result().changed().get(p)),"渐变模型与快照不符");
        return Objects.requireNonNull(active.rows().get(p));
    }

    static boolean render(NatGLayer layer,AxiomWorldRenderContext ctx,ChunkedBlockRegion region,
                          Stamp stamp,Job job,Changes shown,P hit,boolean overWorld,boolean editing) {
        var pointer=new Input(Event.MOVE,stamp,hit,overWorld,editing);
        require(layer.renderWorld(ctx,region,stamp,job,shown,pointer),"诊断预览已失效");
        return layer.presented(shown);
    }

    boolean draw(AxiomWorldRenderContext ctx,ChunkedBlockRegion region,Changes shown,P hit) {
        require(active!=null && shown==active.result() && valid(shown.stamp()),"渐变预览已失效");
        this.region=region;
        boolean visible=render(layer,ctx,region,shown.stamp(),active.job(),shown,hit,hit!=null,false);
        displayed=visible?shown:null;
        return visible;
    }

    void controls(Runnable redraw,Consumer<String> warn) {
        client();
        if (region==null || active==null) return;
        layer.choices(active.job().keys());
        layer.render(layer.save(),next->{
            layer.validateFor(next,active.job().keys());
            layer.load(next);
            displayed=null;
            redraw.run();
        },warn);
    }
    public NatGLayer overlay(){return layer;}
    public Commit gate(){
        client();
        var expected=active;
        return (shown,stop)->{
            client();
            if (expected==null || expected!=active || shown!=displayed || !layer.presented(shown))
                return Result.STALE;
            return expected.confirm(shown,stop);
        };
    }
    private void submit(Map<P,class_2680> rows) {
        require(region!=null && displayed==active.result() && valid(displayed.stamp())
            && rows.equals(active.rows()) && rows.size()==displayed.changed().size(),"渐变提交与预览不符");
        NatSession.send(region,rows.size(),"状态渐变 · "+rows.size());
    }
    public void clear() {
        client();
        var previous=active;
        active=null;displayed=null;region=null;live=null;requestId++;
        layer.reset();
        layer.load(Fragment.off(Slot.G));
        if (previous!=null) previous.close();
    }
}
