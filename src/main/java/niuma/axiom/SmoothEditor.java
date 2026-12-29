package niuma.axiom;

import java.util.*;
import static niuma.axiom.SmoothSettings.*;
import static imgui.moulberry92.ImGui.*;
import imgui.moulberry92.type.*;

/** Draft-only editor. Rows keep their own weight input as they move. */
final class SmoothEditor {
 static final String POPUP="编辑状态值###niuma_smooth_values";
 static final String PAYLOAD="NSS1_VALUE_ROW";
 private boolean automatic,gradient;
 final Spec spec;final Rule draft;
 private final Map<String,List<net.minecraft.class_2248>> sources=new HashMap<>();
 List<net.minecraft.class_2248> sources(String value){
  return sources.computeIfAbsent(value,v->spec.sources.stream()
   .filter(block->spec.properties.get(block).method_11900(v).isPresent()).toList());
 }
 private void icons(String value){SmoothPanel.sourceIcons(spec,sources(value),value);}
 final List<ImString> weights=new ArrayList<>();
 String problem="",conflict="";
 SmoothEditor(Spec spec,Rule rule){
  this.spec=spec;draft=rule.copy();automatic=!spec.bool()&&rule.height==rule.items.size();sync();
 }
 private void sync(){
  weights.clear();
  for(var row:draft.items)weights.add(new ImString(row.weight()==null?"":row.weight().toString(),48));
 }
 void move(int i,int j){
  if(i<0||i>=draft.items.size()||j<0||j>=draft.items.size()||i==j)return;
  draft.items.add(j,draft.items.remove(i));weights.add(j,weights.remove(i));
 }
 void reverse(){Collections.reverse(draft.items);Collections.reverse(weights);}
 private boolean readWeights(){
  problem="";
  if(spec.bool())return true;
  for(int i=0;i<weights.size();i++){
   var raw=weights.get(i).get().trim();
   try{
    Double n=raw.isEmpty()?null:Double.valueOf(raw);
    if(n!=null&&(!(n>=0)||n>1e12))throw new NumberFormatException();
    draft.items.set(i,new Item(draft.items.get(i).value(),n));
   }catch(NumberFormatException ex){problem="索引 "+i+" 的权重须为空或非负有限数";return false;}
  }
  if(draft.items.isEmpty()){problem="至少添加一个状态值";return false;}
  return true;
 }
 private void list(){
  textWrapped("拖动 = 调序。留空按 1，0 只保留索引。条形图为列表相对权重，不代表区域占比。");
  int from=-1,to=-1,remove=-1;
  boolean valid=readWeights();
  double total=valid?draft.total():0;
  if(beginChild("##rows",-1f,Math.max(4*getFrameHeight(),getContentRegionAvailY()-getFrameHeightWithSpacing()*8),true)){
   for(int i=0;i<draft.items.size();i++){
    pushID(i);Item item=draft.items.get(i);
    button("=",getFrameHeight(),getFrameHeight());
    if(beginDragDropSource()){
     setDragDropPayload(PAYLOAD,Integer.valueOf(i));textUnformatted(i+"  "+item.value());endDragDropSource();
    }
    if(beginDragDropTarget()){
     if(acceptDragDropPayload(PAYLOAD) instanceof Integer n){from=n;to=i;}
     endDragDropTarget();
    }
    sameLine();textUnformatted(Integer.toString(i));sameLine();icons(item.value());
    if(getContentRegionAvailX()>getFontSize()*7)sameLine();
    float room=getContentRegionAvailX(),em=getFontSize();
    setNextItemWidth(Math.max(3*em,room*.43f));
    if(beginCombo("##value",item.value())){
     for(String value:spec.allowed)if(selectable(value))draft.items.set(i,new Item(value,item.weight()));
     endCombo();
    }
    if(room>12*em)sameLine();
    setNextItemWidth(Math.max(3*em,room*.26f));inputText("%##weight",weights.get(i));
    sameLine();if(smallButton("×"))remove=i;
    double share=total>0?item.w()/total:0;
    progressBar((float)share,-1f,em*1.1f,String.format(Locale.ROOT,"%.2f%%",100*share));
    popID();
   }
  }
  endChild();
  if(remove>=0){draft.items.remove(remove);weights.remove(remove);}
  else if(from>=0)move(from,to);
  if(button("+ 添加值")&&draft.items.size()<65536){
   draft.items.add(new Item(spec.allowed.first(),null));weights.add(new ImString("",48));
  }
  sameLine();if(button("反转"))reverse();
  if(getContentRegionAvailX()>getFontSize()*10)sameLine();
  if(button("恢复默认顺序")){draft.defaults(spec);sync();}
  String[] choices={"首次","中间（偶数取前）","末次"};
  if(beginCombo("重复值映射",choices[draft.occurrence.ordinal()])){
   for(var o:Occurrence.values())if(selectable(choices[o.ordinal()]))draft.occurrence=o;
   endCombo();
  }
 }
 boolean render(SmoothSettings settings){
  gradient=true;return render(settings,next->settings.rules.put(spec.key,next.rules.get(spec.key)));
 }
 boolean render(SmoothSettings settings,java.util.function.Consumer<SmoothSettings> accept){
  var vp=getMainViewport();float em=getFontSize();
  setNextWindowPos(vp.getCenterX(),vp.getCenterY(),8,.5f,.5f);
  setNextWindowSize(Math.min(vp.getWorkSizeX()*.94f,em*34),Math.min(vp.getWorkSizeY()*.90f,em*(spec.bool()?20:36)),8);
  if(!beginPopupModal(POPUP))return isPopupOpen(POPUP);
  boolean keep=true;
  SmoothPanel.sourceIcons(spec);sameLine();
  textWrapped(spec.name+" · "+spec.type()+" · "+spec.allowed.size()+" 个合法值");
  if(isItemHovered())setTooltip(String.join("\n",spec.owners.keySet()));
  if(spec.bool()){
   for(int i=0;i<2;i++){
    var v=draft.items.get(i).value();
    icons(v);sameLine();textUnformatted(i+"   "+v);
   }
   if(button("反转布尔顺序"))reverse();
   draft.threshold=SmoothPanel.slider("切换阈值",draft.threshold,0,1);
   textWrapped("小于阈值选索引 0，达到阈值选 1。抖动先于判定。");
  }else list();
  if(!spec.bool()&&checkbox("按列表长度自动换算",automatic))automatic=!automatic;
  if(automatic){
   draft.height=draft.items.size();
   sameLine();textUnformatted("每格 "+draft.items.size()+" 个索引");
  }else draft.height=SmoothPanel.numeric("每格索引偏移 H",draft.height,-1e6,1e6);
  if(isItemHovered())setTooltip(gradient?"参考高度每高于当前格一格，增加 H 个索引。手填 0 关闭高度换算。":
      "Y 和 XYZ 模式下每上升一格增加 H 个索引。手填 0 关闭此属性的换算。");
  boolean valid=readWeights();
  if(!valid)textWrapped(problem);
  else if(draft.total()==0)textWrapped("所有权重为零，保存后此键暂停执行。");
  if(!conflict.isBlank())textWrapped(conflict);
  if(button("确定")&&valid){
   try{
    require(settings.catalog.specs.get(spec.key)==spec,"属性已变化，请取消后重新编辑");
    draft.validate(spec);
    var next=settings.snapshot();next.rules.put(spec.key,draft.copy());
    accept.accept(next);
    closeCurrentPopup();keep=false;
   }catch(IllegalArgumentException ex){conflict=Objects.toString(ex.getMessage(),"请检查属性设置");}
  }
  sameLine();if(button("取消")||isKeyPressed(imgui.moulberry92.flag.ImGuiKey.Escape)){
   closeCurrentPopup();keep=false;
  }
  endPopup();return keep;
 }
}
