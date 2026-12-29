package niuma.axiom;

import com.moulberry.axiom.mask.MaskManager;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.render.*;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.Tool;
import com.moulberry.axiom.tools.ToolManager;
import java.lang.ref.WeakReference;
import java.util.*;
import net.minecraft.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;

/** Client lifetime for native selection and extended strokes. The original geometry
 * pather remains the only producer of brush points. No new global callbacks. */
final class NatCanvas implements NatDPanel.NatDHost {
    private final StateSmoothTool tool;
    private final SmoothPanel panel;
    private final NatDPanel area=new NatDPanel(this);
    private final NatGLayer layer=new NatGLayer();
    private ChunkedBlockRegion region=new ChunkedBlockRegion(),buffer=new ChunkedBlockRegion();

    private WeakReference<class_638> level=new WeakReference<>(null);
    private WeakReference<SelectionBuffer> selection=new WeakReference<>(null);
    private long worlds,tools,settings,masks,selections,requests,size,volume;
    private int[] modes;
    private String lua;
    private boolean scripting,owned,ready,wasShown,extended;
    private Stamp context,stamp;
    private NatReadSet reads;
    private NatDArea cache;
    private NatSession run;
    private Job noTargets;
    private AxiomWorldRenderContext frame;

    private Iterator<Map.Entry<P,class_2680>> adding;
    private int drawingSize;
    private String progress="";
    private long drawDeadline;

    NatCanvas(StateSmoothTool tool){
        this.tool=tool;panel=tool.panel;
        panel.ext.bind(area,layer,this::invalidate);
    }
    private void invalidate(){
        settings++;
        if(area.busy())area.reset();
        if(extended)tool.endStroke();
    }
    private void context(){
        var now=class_310.method_1551().field_1687;
        if(now!=level.get()||context==null){
            if(context!=null){
                panel.ext.reset();
                clear();
                panel.dismiss();
            }
            level=new WeakReference<>(now);worlds++;
            String dim=now==null?"":now.method_27983().method_29177().toString();
            context=new Stamp(dim,worlds,tools,0,0,0,0);
        }
        panel.ext.context(context);
    }
    public Stamp current(){
        if(context==null||level.get()==null||level.get()!=class_310.method_1551().field_1687
            ||ToolManager.getCurrentTool()!=tool.owner)return null;
        var buffer=com.moulberry.axiom.clipboard.Selection.getSelectionBuffer();
        long n=buffer.isEmpty()?0:buffer.size();
        if(selection.get()!=buffer||size!=n){selection=new WeakReference<>(buffer);size=n;selections++;}
        if(!Arrays.equals(modes,MaskManager.mode)||scripting!=MaskManager.useLuaScript||!Objects.equals(lua,MaskManager.luaScript)){
            modes=MaskManager.mode==null?null:MaskManager.mode.clone();
            scripting=MaskManager.useLuaScript;lua=MaskManager.luaScript;masks++;
        }
        return new Stamp(context.dimension(),worlds,tools,settings,masks,selections,requests);
    }
    public boolean allowed(){return current()!=null&&tool.allowed(panel.s.freeze)&&!panel.editing();}
    private boolean valid(){return stamp!=null&&stamp.equals(current())&&allowed();}
    boolean busy(){return area.busy()||panel.ext.editing();}
    boolean cancellable(){return busy();}
    boolean selectionMode(){return area.selectionMode();}
    boolean enabled(){return tool.gradient!=null||panel.s.cross||panel.ext.enabled(panel.s);}
    boolean drawing(){return extended;}
    void options(){
        context();
        if(extended)panel.renderExtended(tool.active.limitNote()+progress+(reads!=null&&reads.warned?" · 超过 2000 万次，可按 Esc 取消":""));
        else panel.render(tool.active);

    }
    private static P hit(){
        if(!EditorUI.isMainFrameHovered())return null;
        var ray=Tool.raycastBlock();
        if(ray==null)return null;
        var p=ray.getBlockPos();
        return new P(p.method_10263(),p.method_10264(),p.method_10260());
    }
    void leave(){
        tools++;
        panel.ext.reset();
        clear();
        context=null;level.clear();selection.clear();
    }
    void cancel(){panel.ext.reset();clear();}
    void finishBrush(){if(extended)clear();}
    private void release(){
        if(owned){owned=false;ChunkRenderOverrider.release(tool.overlayId());}
    }
    private void rebuild(){
        if(run!=null)run.close();
        run=null;adding=null;noTargets=null;ready=wasShown=false;
        buffer.clear();layer.clear();
    }
    private void clearPreview(){rebuild();release();region.clear();}
    private void keepVisible(){
        if(owned&&region.count()>0&&layer.nativeModel())NatGAxiom.renderModels(frame,region);
    }
    public void clear(){
        clearPreview();
        extended=false;reads=null;cache=null;volume=0;stamp=null;requests++;progress="";
    }
    private void progress(Progress p){progress=p.stage()+" · "+p.finished()+" / "+p.total();}
    private void send(Map<P,class_2680> rows){
        require(valid()&&ready&&layer.presented(run.result())&&rows.equals(run.rows()),"预览已失效，未提交");
        NatSession.send(region,rows.size(),(tool.gradient==null?"状态平滑 · ":"状态渐变 · ")+rows.size());
    }
    public NatDPanel.NatDRequest begin(Selection selected,NatDArea cache){
        panel.validateSeed();
        require(allowed(),"无编辑权限或设置未完成");
        var s=panel.s.snapshot();
        requests++;stamp=current();this.cache=cache;
        var world=level.get();
        reads=new NatReadSet(s,selected,()->new SmoothWorld(world));
        return new NatDPanel.NatDRequest(stamp,new NatDRead(selected,reads,s),
            (id,targets,report)->run=new NatSession(id,targets,reads,cache,Set.of(),
                0,null,null,report,this::valid,this::send),
            (shown,stop)->run!=null&&wasShown?run.confirm(shown,stop):Result.STALE);
    }
    public Read fresh(Selection selected){return new NatDRead(selected,new SmoothWorld(level.get()),reads.s);}

    // Assemble the complete submit region independently of the displayed layer.
    private boolean models(){
        if(run==null)return true;
        if(ready&&owned!=layer.nativeModel()){ready=wasShown=false;adding=null;}
        if(ready)return true;
        if(adding==null){
            buffer.clear();
            adding=run.rows().entrySet().iterator();
        }
        while(adding.hasNext()){
            if(System.nanoTime()>=drawDeadline){keepVisible();return false;}
            reads.charge(1);
            var e=adding.next();var p=e.getKey();
            buffer.addBlock(p.x(),p.y(),p.z(),e.getValue());
        }
        require(buffer.count()==run.rows().size(),"模型数量不符，预览已取消");
        // Publish only a complete replacement, in the same frame as the override update.
        if(layer.nativeModel()){
            if(!owned){ChunkRenderOverrider.acquire(tool.overlayId());owned=true;}
            else ChunkRenderOverrider.clear();
            run.rows().forEach((p,b)->ChunkRenderOverrider.setBlock(p.x(),p.y(),p.z(),b));
        }else release();
        var previous=region;region=buffer;buffer=previous;buffer.clear();adding=null;
        return ready=true;
    }
    public boolean show(Changes shown){
        if(!valid()||!stamp.equals(shown.stamp())||!models())return false;
        if(cache!=null)layer.skips(cache.excluded());
        if(run==null&&noTargets==null){
            var s=reads.s;
            noTargets=new Job(new Snapshot(stamp,List.of(),cache.cells()),Params.of(s),
                NatEngine.plan(reads.registry,s,s.options).keys(),s.options);
        }
        var hit=panel.editing()?null:hit();
        return wasShown=NatHost.render(layer,frame,region,stamp,run==null?noTargets:run.job(),
            shown,hit,hit!=null,panel.editing());
    }
    boolean world(AxiomWorldRenderContext ctx){
        context();
        if(!area.selectionMode())return false;
        com.moulberry.axiom.clipboard.Selection.render(ctx,true);
        if(Tool.cancelUsing()){area.reset();return true;}
        frame=ctx;
        try{
            drawDeadline=System.nanoTime()+3_000_000L;
            area.tick(new Slice(drawDeadline,Tool::cancelUsing,n->{}));
        }finally{frame=null;}
        return true;
    }

    boolean start(SmoothStroke stroke,long volume){
        if(!enabled())return false;
        context();
        require(allowed(),"世界、工具或权限变化");
        this.volume=volume;
        var world=level.get();
        reads=new NatReadSet(stroke.s,NatDSelection.current(),()->new SmoothWorld(world));
        stroke.extended=true;extended=true;progress="正在采集笔刷 · Esc 取消";
        return true;
    }
    void draw(SmoothStroke stroke,AxiomWorldRenderContext ctx){
        frame=ctx;
        try{
            if(stamp!=null&&!valid()){stroke.cancel("选区、工具或蒙版已变化，已取消");return;}
            if(stroke.path.isEmpty()){if(stroke.released)stroke.cancel("未采集到方块");return;}
            // Coalesce growth while a complete preview is in flight. Reuse original
            // reads, never carry the charge for a superseded computation forward.
            boolean finalFade=stroke.released&&tool.gradient!=null&&(reads.s.edge||reads.terrain);
            if(run==null||(wasShown||finalFade)&&drawingSize!=stroke.path.size()){
                rebuild();requests++;stamp=current();
                drawingSize=stroke.path.size();
                reads.work=0;reads.warned=false;reads.vertical.clear();
                run=new NatSession(stamp,stroke.path,reads,null,Set.of(),volume,
                    tool.gradient,tool.gradient==null?null:new NatHGradient(new NatHGradient.NatHGeometry(tool.gradient)),
                    this::progress,this::valid,this::send);
            }
            drawDeadline=System.nanoTime()+3_000_000L;
            var slice=new Slice(drawDeadline,Tool::cancelUsing,n->{});
            if(!run.advance(slice)){keepVisible();return;}
            var result=run.result();
            if(!ready)NatLimit.check(reads.work+2L*reads.cells.size()+2L*run.rows().size()<=SmoothStroke.MAX_WORK,
                "剩余预算不足以完成预览和复核");
            var stats=stroke.stats;
            stats.scanned=drawingSize;
            stats.changed=result.changed().size();
            stats.estimate=reads.work;
            stats.diagnostics=result.counts();
            stats.valid=Math.toIntExact(result.counts().getOrDefault("valid",0L));
            progress=tool.gradient!=null&&reads.s.edge?
                "主体修改 "+result.counts().getOrDefault("H_CORE_CHANGED",0L)+" 格 · 外围修改 "+
                result.counts().getOrDefault("H_EDGE_CHANGED",0L)+" 格 · Esc 取消":
                "预计修改 "+stats.changed+" / "+drawingSize+" 格 · Esc 取消";
            if(tool.gradient!=null&&reads.terrain)
                progress+=" · 增加 "+result.counts().getOrDefault("ADDED",0L)+" 格 · 减少 "+result.counts().getOrDefault("REMOVED",0L)+" 格";
            boolean previous=wasShown;
            if(!show(result))return;
            stroke.accepted(drawingSize);
            if(!previous||!stroke.released||drawingSize!=stroke.path.size())return;
            if(stats.changed==0){stroke.cancel("没有可写的变化，请检查蒙版、方向和状态列表");return;}
            if(!run.review(new Slice(System.nanoTime()+3_000_000L,Tool::cancelUsing,n->{})))return;
            Result outcome=run.confirm(result,Tool::cancelUsing);
            if(outcome!=Result.SENT){stroke.cancel("世界、选区、权限或蒙版变化，已取消");return;}
            stroke.submitted=true;stroke.message=stroke.limitNote()+"已交给 Axiom 历史记录";
        }catch(NatLimit exhausted){
            if(stroke.fallback(exhausted,drawingSize)){
                rebuild();keepVisible();progress="正在恢复最后可完成的笔印";
            }
        }finally{frame=null;}
    }
}
