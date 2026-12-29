package niuma.axiom;

import java.util.*;
import java.nio.file.Path;
import com.moulberry.axiom.custom_blocks.CustomBlockState;
import com.moulberry.axiom.editor.*;
import com.moulberry.axiom.editor.widgets.*;
import com.moulberry.axiom.tools.Tool;
import net.minecraft.*;
import imgui.moulberry92.type.*;
import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.SmoothSettings.*;

final class SmoothPanel {
 SmoothSettings s=new SmoothSettings();
 final NatOptions ext=new NatOptions();
 BrushWidget brush=new BrushWidget();
 private static final String MANAGE="保存与管理###niuma_smooth_preset";
 private SmoothPresets presets;
 private SearchableCombo combo;
 SmoothStroke.Stats last=new SmoothStroke.Stats();
 private ImString seed,title;
 private boolean managing;
 private Path selected;
 private SelectBlockWidget picker;
 private int target;
 private SmoothEditor draft;
 private Runnable pending;
 String status="";
 boolean editing(){return managing||picker!=null||draft!=null||ext.editing();}
 void dismiss(){managing=false;picker=null;draft=null;pending=null;ext.dismiss();}
 void warn(Exception e){status="操作未完成 · "+Objects.toString(e.getMessage(),e.getClass().getSimpleName());}
 void validateSeed(){
  if(seed!=null)try{s.seed=Long.parseLong(seed.get().trim());}
  catch(NumberFormatException ex){throw new IllegalArgumentException("随机种子需要 64 位有符号整数");}
 }
 SmoothPresets.Brush brushData(){
  var tag=new class_2487();brush.writeSettings(tag);return SmoothPresets.Brush.from(tag);
 }
 String dump(){validateSeed();return SmoothPresets.encode(s,brushData());}
 void load(SmoothPresets.FileData data){
  var next=new BrushWidget();next.loadSettings(data.brush().toTag());
  var incoming=data.settings().snapshot();
  boolean migrated=NatModifiers.migrate(incoming);
  incoming.freeze=true;incoming.convertHeight=true;
  var a=incoming.options.get(ParallelApi.Slot.A);
  var fields=new TreeMap<>(a.fields());
  if(fields.keySet().removeAll(List.of("connect","adjacency","path","exposed","top"))){
   var parts=new EnumMap<ParallelApi.Slot,ParallelApi.Fragment>(ParallelApi.Slot.class);
   parts.putAll(incoming.options.fragments());
   if(fields.isEmpty())parts.remove(ParallelApi.Slot.A);
   else parts.put(ParallelApi.Slot.A,new ParallelApi.Fragment(ParallelApi.Slot.A,1,fields));
   incoming.options=new ParallelApi.Options(parts);
  }
  ext.install(incoming,true);
  dismiss();selected=null;s=incoming;brush=next;seed=null;last=new SmoothStroke.Stats();
  status=migrated?"已迁移旧规则，停用固定、排除和循环。不同方向合并为双向。":"";
 }
 void loadBrushOnly(SmoothPresets.Brush brush){
  var base=s.snapshot();base.options=new ParallelApi.Options(Map.of());
  load(new SmoothPresets.FileData(base,base.catalog.schema,brush));
 }
 void defaults(){
  var next=new SmoothSettings();ext.install(next,true);
  dismiss();s=next;brush=new BrushWidget();seed=null;selected=null;
  last=new SmoothStroke.Stats();status="";
 }
 private void accept(SmoothSettings next){
  ext.install(next,false);s=next;status="";
 }
 void edit(java.util.function.Consumer<SmoothSettings> action){
  var next=s.snapshot();
  action.accept(next);accept(next);
 }
 private void refreshChoices(){
  combo.setElements(presets.choices());
  if(selected!=null&&!presets.files.contains(selected))selected=null;
 }
 private void manage(){
  if(!beginPopupModal(MANAGE)){managing=isPopupOpen(MANAGE);return;}
  managing=true;
  try{
   textUnformatted("预设名称");setNextItemWidth(getFontSize()*18);inputText("##title",title);
   textUnformatted("同名保存保留旧版，改名可另存。");
   if(button("保存")){
    validateSeed();selected=presets.save(title.get(),s,brushData());refreshChoices();
    status="已保存 "+SmoothPresets.label(selected);managing=false;
   }
   sameLine();
   if(button("新建默认"))defaults();
   sameLine();
   if(button("刷新")){presets.scan();refreshChoices();status="已刷新预设列表";}
   if(selected!=null&&button("归档当前版本")){
    presets.archive(selected);selected=null;refreshChoices();
    status="已移至预设目录的 archive，当前设置保留";managing=false;
   }
   if(button("复制平滑预设")){setClipboardText(dump());status="已复制预设";}
   sameLine();
   if(button("从剪贴板载入")){load(SmoothPresets.decode(getClipboardText()));status="已载入剪贴板预设 "+status;}
   if(!status.isBlank())textWrapped(status);
   if(button("关闭")||isKeyPressed(imgui.moulberry92.flag.ImGuiKey.Escape))managing=false;
   if(!managing)closeCurrentPopup();
  }catch(Exception ex){warn(ex);textWrapped(status);}
  finally{endPopup();}
 }
 private void presets(){
  try{
   if(combo==null){
    presets=new SmoothPresets();combo=new SearchableCombo(presets.choices());
    presets.scan();refreshChoices();
   }
   int[] picked={selected==null?0:presets.files.indexOf(selected)+2};
   setNextItemWidth(-getFrameHeight()-getStyle().getItemSpacingX());
   if(combo.render("##PresetCombo",picked)){
    int index=picked[0];
    if(index==0)defaults();
    else if(index==1){
     title=new ImString(selected==null?"新预设":SmoothPresets.label(selected),180);
     status="";managing=true;openPopup(MANAGE);
    }else if(index>=2){
     Path p=presets.files.get(index-2);
     load(presets.open(p));selected=p;status="已载入 "+SmoothPresets.label(p)+" "+status;
    }
   }
   hint("选择预设，或打开保存与管理。保留原生全局蒙版。");
   sameLine();
   if(button("+##smooth_save",getFrameHeight(),getFrameHeight())){
    title=new ImString(selected==null?"新预设":SmoothPresets.label(selected),180);
    status="";managing=true;openPopup(MANAGE);
   }
   hint("另存预设");
   if(managing)manage();
  }catch(Exception ex){warn(ex);}
 }
 static void hint(String message){if(isItemHovered())setTooltip(message);}
 static double slider(String label,double v,float low,float high){
  boolean wide=NatOptionsUi.across(label.length()+7);
  if(!wide)textWrapped(label);
  setNextItemWidth(wide?-calcTextSizeX(label)-getStyle().getItemSpacingX():-1);
  float[] a={(float)v};boolean change=sliderFloat((wide?label:"")+"##"+label,a,low,high,"%.2f",32);
  hint("Ctrl + 单击可精确输入");
  return change&&Float.isFinite(a[0])?Math.clamp((double)a[0],low,high):v;
 }
 static double numeric(String label,double value,double low,double high){
  boolean wide=NatOptionsUi.across(label.length()+7);
  if(!wide)textWrapped(label);
  setNextItemWidth(wide?-calcTextSizeX(label)-getStyle().getItemSpacingX():-1);
  var d=new ImDouble(value);
  return inputDouble((wide?label:"")+"##"+label,d,0,0,"%.3f")&&Double.isFinite(d.get())?Math.clamp(d.get(),low,high):value;
 }
 static void section(String name){ImGuiHelper.separatorWithText(name);}
 private static boolean valid(CustomBlockState x){return (Object)x instanceof class_2680 b&&!b.method_26215();}
 private void change(int i,class_2680 state){
  if(state==null||state.method_26215())throw new IllegalArgumentException("请选择可保存的非空气方块");
  var ids=new ArrayList<>(s.targets);String id=Presets.key(state.method_26204());
  if(Presets.block(id)!=state.method_26204())throw new IllegalArgumentException("方块注册信息不一致");
  if(i<0)ids.add(id);else ids.set(i,id);
  edit(n->n.indexed(ids,n.cross));
 }
 private void select(int i,CustomBlockState drop,boolean middle,boolean click){
  if(drop!=null)pending=()->{
   if(!valid(drop))throw new IllegalArgumentException("仅支持实际注册的非空气状态");
   change(i,(class_2680)(Object)drop);
  };
  else if(middle)pending=()->change(i,Tool.getActiveBlock());
  else if(click)pending=()->{
   target=i;picker=new SelectBlockWidget(false);picker.setFilter(SmoothPanel::valid);picker.open();
  };
 }
 private void targets(){
  int size=Math.round(getFrameHeight()*1.2f);
  for(int i=0;i<s.targets.size();i++){
   String id=s.targets.get(i);var b=s.catalog.blocks.get(id);int row=i;
   var custom=(CustomBlockState)(Object)b.method_9564();
   pushID(id);
   String name=class_1074.method_4662(b.method_9539());
   int click=ImGuiHelper.blockStateButtonLeftOrRightClick(custom,getID("block"),size);
   boolean middle=isItemClicked(2);
   hint(name+"\n"+id+"\n左键改选 · 中键取当前方块 · 支持拖入调色板方块");
   select(i,ImGuiHelper.blockStateDragDrop(custom),middle,(click&1)!=0);
   sameLine();if(smallButton("×"))pending=()->edit(n->{var ids=new ArrayList<>(n.targets);ids.remove(row);n.indexed(ids,n.cross);});
   sameLine();textWrapped(name);hint(name+"\n"+id);
   popID();
  }
  boolean add=button("+ 添加方块"),middle=isItemClicked(2);
  hint("点击搜索，拖入调色板方块，或在世界选块后中键取当前方块");
  select(-1,ImGuiHelper.blockStateDragDropTarget(),middle,add);
  NatOptionsUi.next(15);
  if(checkbox("跨方块类型",s.cross))pending=()->{
   edit(n->n.indexed(n.targets,!n.cross));status="分组已更新。合并不同值域时请重新核对属性勾选和顺序。";
  };
  NatOptionsUi.help("开启后也处理未添加但带有兼容同名属性的方块。保留各自材质和未选属性。");
  if(s.cross){
   if(checkbox("按比例匹配",s.proportional))pending=()->edit(n->n.proportional=!n.proportional);
   NatOptionsUi.help("默认按原值匹配。开启后整数按合法值顺序换算，例如 8 层中的 4 对应 16 层中的 8。");
  }
  if(!s.targets.isEmpty()&&smallButton("清空目标"))pending=()->edit(n->n.indexed(List.of(),n.cross));
 }
 static void sourceIcons(Spec spec){
  sourceIcons(spec,spec.sources,null);
 }
 static void sourceIcons(Spec spec,List<class_2248> blocks,String value){
  float side=getFrameHeight();
  int room=Math.max(1,(int)((getContentRegionAvailX()-getFontSize()*8)/(side+getFontSize()*.6f)));
  int shown=Math.min(blocks.size(),Math.min(value==null?4:2,room));
  for(int i=0;i<shown;i++){
   if(i>0)sameLine();
   var block=blocks.get(i);
   var model=block.method_9564();
   if(value!=null){
    var prop=spec.properties.get(block);
    var parsed=prop.method_11900(value);
    if(parsed.isPresent())model=(class_2680)model.method_11657(prop,parsed.get());
   }
   var state=(CustomBlockState)(Object)model;
   float x=getCursorScreenPosX(),y=getCursorScreenPosY();
   ImGuiHelper.drawBlockState(getWindowDrawList(),state,x,y,side);
   dummy(side,side);
   hint(class_1074.method_4662(block.method_9539())+"\n"+Presets.key(block));
  }
  if(blocks.size()>shown){
   sameLine();textUnformatted("+"+(blocks.size()-shown));
   if(isItemHovered())setTooltip(String.join("\n",blocks.stream().map(Presets::key).toList()));
  }
 }
 static boolean propertyEditor(Spec spec,String help){
  float space=getStyle().getItemSpacingX(), reserve=calcTextSizeX("编辑列表")+getStyle().getFramePaddingX()*2+space;
  sameLine();
  float available=getContentRegionAvailX();
  if(available<reserve+getFontSize()*2){newLine();available=getContentRegionAvailX();}
  float at=getCursorPosX()+available-reserve+space;
  if(available<reserve+getFontSize()*2){
   textWrapped(spec.name);hint(help);
   return smallButton("编辑列表");
  }
  pushTextWrapPos(at-space);
  textWrapped(spec.name);
  popTextWrapPos();hint(help);
  sameLine(at);
  return smallButton("编辑列表");
 }
 private void properties(){
  if(s.catalog.specs.isEmpty()){textWrapped("先添加具有可枚举属性的方块。");return;}
  if(smallButton("全选"))pending=()->edit(n->n.rules.values().forEach(r->r.enabled=true));
  sameLine();if(smallButton("取消全选"))pending=()->edit(n->n.rules.forEach((id,r)->r.enabled=ext.bound(id)));
  for(var spec:s.catalog.specs.values()){
   pushID(spec.key);var r=s.rules.get(spec.key);
   boolean bound=ext.bound(spec.key);
   beginDisabled(bound);
   if(checkbox("##on",r.enabled)&&!bound)pending=()->edit(n->n.rules.get(spec.key).enabled=!r.enabled);
   sameLine();sourceIcons(spec);
   if(propertyEditor(spec,spec.key+"\n"+String.join("\n",spec.owners.keySet()))&&!bound)
    pending=()->{draft=new SmoothEditor(spec,r);openPopup(SmoothEditor.POPUP);};
   endDisabled();
   if(bound)textWrapped("已由绑定组控制。解除绑定后恢复独立规则。");
   else if(!spec.bool()){
    if(s.shift(r)==r.items.size())textWrapped("高度换算 · 每格 "+r.items.size()+" 个索引");
    else if(s.shift(r)==0)textWrapped("高度换算已关闭");
    else textWrapped("自定义高度换算 · 每格 "+r.height+" 个索引");
   }
   if(!bound&&r.total()==0)textWrapped("权重全零，此键已停用");
   popID();
  }
 }
 private void sampling(){
  String[] names={"Box 均值","Gaussian 高斯","Median 中值","Bilateral 双边","Binomial 二项式","线性（三角核）"};
  setNextItemWidth(-getFontSize()*5);
  if(beginCombo("算法##algorithm",names[s.algorithm.ordinal()])){
   for(var a:Algorithm.values())if(selectable(names[a.ordinal()]))s.algorithm=a;
   endCombo();
  }
  if(s.algorithm==Algorithm.Gaussian)s.sigma=numeric("标准差",s.sigma,.001,1e6);
  if(s.algorithm==Algorithm.Bilateral){
   s.sigmaSpace=numeric("空间标准差",s.sigmaSpace,.001,1e6);
   s.sigmaIndex=numeric("索引标准差",s.sigmaIndex,.001,1e6);
  }
  s.mix=slider("混合强度 %",s.mix*100,0,100)/100;
  ext.modifiers(s);
  section("邻域");
  int[] radius={s.radius};setNextItemWidth(-getFontSize()*7);
  if(sliderInt("邻域半径##radius",radius,1,8))s.radius=Math.clamp(radius[0],1,8);
  NatOptionsUi.help("邻域控制每个位置的采样半径，笔刷控制覆盖范围。大邻域和多轮迭代会更快达到计算上限。");
  if(radioButton("立方体",s.domain==Domain.CUBE))s.domain=Domain.CUBE;
  NatOptionsUi.next(16);
  if(radioButton("球形",s.domain==Domain.SPHERE))s.domain=Domain.SPHERE;
  NatOptionsUi.next(16);
  if(checkbox("包含中心",s.center))s.center=!s.center;
  if(checkbox("平滑边缘",s.edge))s.edge=!s.edge;
  hint("允许读取范围外一个邻域半径，增减修饰符额外检查上方和下方相邻格。");
  NatOptionsUi.next(16);

 }
 private void offset(){
  if(radioButton("关闭",s.offset==Offset.OFF))pending=()->edit(n->n.selectOffset(Offset.OFF));
  NatOptionsUi.next(17);
  if(radioButton("Y 高度差",s.offset==Offset.Y))pending=()->edit(n->n.selectOffset(Offset.Y));
  NatOptionsUi.next(17);
  if(radioButton("XYZ 距离",s.offset==Offset.XYZ))pending=()->edit(n->n.selectOffset(Offset.XYZ));
  NatOptionsUi.help("Y 高度差换算相邻方块的层数。XYZ 也换算高度，同时按距离衰减。");
  if(s.offset==Offset.Y){
   s.k=numeric("高处额外权重 k",s.k,0,1e6);
   hint("0 表示不额外加权，高度换算仍然有效。");
  }else if(s.offset==Offset.XYZ){
   s.k=numeric("距离衰减系数 k",s.k,0,1e6);
   hint("按三轴距离降低远处样本的权重。同时按 Y 高度差换算索引。");
  }
  if(!s.rules.isEmpty()){
   if(button("套用列表长度"))pending=()->edit(n->n.catalog.specs.forEach((id,spec)->{
    var rule=n.rules.get(id);rule.height=spec.bool()?0:rule.items.size();
   }));
   hint("将各非布尔属性的每格偏移重置为当前列表长度。旧预设中手填的 0 表示关闭。");
   NatOptionsUi.next(16);
  }
  if(s.hasLayerScale()){
   if(button("套用标准层高"))pending=()->{
    edit(SmoothSettings::useLayerScale);status="已启用 Y 高度换算，高处额外权重为 0";
   };
   hint("按 layers 的合法值恢复每格层数，启用换算并将额外权重设为 0。保留属性勾选与顺序。");
  }
 }
 private void random(){
  if(seed==null)seed=new ImString(Long.toString(s.seed),40);
  setNextItemWidth(-getFontSize()*10);
  if(inputText("随机种子##seed",seed)){
   try{validateSeed();status="";}catch(IllegalArgumentException ex){warn(ex);}
  }
  sameLine();
  if(button("随机")){s.seed=java.util.concurrent.ThreadLocalRandom.current().nextLong();seed.set(Long.toString(s.seed));status="";}
  s.jitter=slider("抖动强度",s.jitter,0,Math.max(2,(float)s.jitter));
  NatOptionsUi.help("随机扰动输出索引。0 关闭。开启增减方块时，抖动也可能使索引越界。");
 }
 private void advanced(){
  if(checkbox("显示跳过统计",s.showStats))s.showStats=!s.showStats;
 }
 void renderExtended(String progressText){
  pushID(StateSmoothTool.ID);
  try{
   textUnformatted("状态平滑工具");
   textWrapped(progressText);
   ext.ensure(s);
   ext.diagnostics(s,message->status=message);
   if(!status.isBlank())textWrapped(status);
  }catch(RuntimeException ex){warn(ex);}
  finally{popID();}
 }
 void render(SmoothStroke stroke){
  pushID(StateSmoothTool.ID);
  try{renderInner(stroke);}
  catch(RuntimeException ex){warn(ex);textWrapped(status);}
  finally{popID();}
 }
 private void renderInner(SmoothStroke stroke){
  textUnformatted("状态平滑工具");hint("笔刷松开提交，选区预览后手动应用。Esc 取消。");
  if(stroke==null){
   ext.ensure(s);
   if(ext.exclusive()){
    if(!status.isBlank())textWrapped(status);
    ext.controls(s,message->status=message);
    return;
   }
   beginDisabled(ext.pending());
   try{
    if(!ext.busy()){
     section("目标方块");NatOptionsUi.list(this::targets);
     section("状态属性");NatOptionsUi.list(this::properties);
    }
    ext.range(s,message->status=message);
    if(ext.busy())ext.diagnostics(s,message->status=message);
   }finally{endDisabled();}
   if(!status.isBlank())textWrapped(status);
   else if(s.targets.isEmpty())textWrapped("请先添加目标方块，再勾选要平滑的状态属性。");
   else if(s.rules.values().stream().noneMatch(r->r.enabled))textWrapped("请在状态属性中勾选要平滑的键。");
   if(ext.busy()){textWrapped("切换诊断不会重算。修改设置前请先取消选区预览。");return;}
   beginDisabled(ext.pending());
   try{
    if(!ext.selection())brush.displayImgui();
    ext.surface(s);
    section("平滑选项");sampling();
   }finally{endDisabled();}
   ext.controls(s,message->status=message);
   beginDisabled(ext.pending());
   try{
    section("坐标偏移");offset();
    section("噪声");random();
    section("高级选项");advanced();
    ext.diagnostics(s,message->status=message);
    section("预设");presets();
   }finally{endDisabled();}
   try{
    if(pending!=null){var f=pending;pending=null;f.run();}
    if(picker!=null){
     var vp=getMainViewport();setNextWindowPos(vp.getCenterX(),vp.getCenterY(),8,.5f,.5f);
     picker.render("目标方块",EditorUI.getBlockList());var value=picker.getResultState();
     if(value!=null){picker=null;change(target,(class_2680)(Object)value);}
     else if(!isPopupOpen("",imgui.moulberry92.flag.ImGuiPopupFlags.AnyPopupId))picker=null;
    }
    if(draft!=null&&!draft.render(s,this::accept))draft=null;
   }catch(RuntimeException ex){dismiss();warn(ex);}
  }else textWrapped(stroke.limitNote()+(stroke.released?"正在完成计算及复核 · Esc 取消":"按住右键预览 · 松开提交 · Esc 取消"));
  var stats=stroke==null?last:stroke.stats;
  if(stroke!=null&&stroke.complete()&&stats.changed==0)textWrapped(stroke.s.mix==0?"混合强度为 0":stats.noChange());
  if(stats.estimate>SmoothStroke.WARNING)textWrapped("大笔刷 · 预计采样 "+stats.estimate+" 次，请等待或按 Esc 取消");
  textWrapped((stroke==null?"上笔修改 ":"预计修改 ")+stats.changed);
  if(s.showStats){
   textWrapped("跳过 "+stats.skipped()+" · 已扫描 "+stats.scanned+" · 有效 "+stats.valid);
   {
    textWrapped("属性原因按键计数，同一方块可有多项。");
    stats.details.forEach((reason,count)->textWrapped(reason.label+"  "+count));
    stats.diagnostics.forEach((reason,count)->textWrapped(NatGDetail.explain(reason)+"  "+count));
   }
  }
 }
}
