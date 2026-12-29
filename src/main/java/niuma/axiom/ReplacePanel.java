package niuma.axiom;

import static imgui.moulberry92.ImGui.*;
import static imgui.moulberry92.flag.ImGuiTableColumnFlags.*;
import static niuma.axiom.Replace.*;
import com.moulberry.axiom.custom_blocks.CustomBlockState;
import com.moulberry.axiom.editor.*;
import com.moulberry.axiom.editor.widgets.*;
import com.moulberry.axiom.tools.Tool;
import net.minecraft.*;
import java.util.*;

final class ReplacePanel {
 private static final String PROPS="方块属性###natProperties";
 private static final String HELP="启用整类规则，复制同名属性。目标没有的属性忽略，目标独有值保留。\n同名值不兼容时跳过整个方块。完整状态优先，按指定值替换。\n关闭后仅执行完整状态。不迁移容器物品、机器数据等方块实体信息。";
 private static String notice="";
 private static boolean draft;
 // Source key + original target identify the committed row while editing a copy.
 private static Slot editRow;
 private static SelectBlockWidget picker;
 private static BlockStateWidget editor;
 private static Slot picking,editing,request;
 private static Runnable pending;
 // Null key denotes an unfinished draft. Bind popups to source keys, not row numbers.
 static record Slot(Object key,boolean source,class_2680 original){
   Slot(Object key,boolean source){
     this(key,source,key instanceof class_2248?general.get(key):exact.get(key));
   }
   boolean group(){return key==null?whole:key instanceof class_2248;}
   class_2680 state(){
     if(key==null)return source?from:to;
     if(group())return source?((class_2248)key).method_9564():general.get(key);
     return source?(class_2680)key:exact.get(key);
   }
   boolean current(){
     return original!=null && original.equals(group()?general.get(key):exact.get(key));
   }
   void set(class_2680 s){
     if(s==null||s.method_26215()){notice="请选择非空气方块";return;}
     notice="";
     if(key==null){
       if(source){from=s;if(to==null)request=new Slot(null,false);}else to=s;
     }else if(!current()){
       notice="规则已变更，请重新选择该行";
     }else if(!source){
       if(group())general.replace((class_2248)key,s);else exact.replace((class_2680)key,s);
     }else{
       boolean ok=group()?revise(general,(class_2248)key,s.method_26204()):revise(exact,(class_2680)key,s);
       if(!ok)notice="来源已存在或规则已更改，未覆盖原规则";
     }
   }
 }
 static void beginEdit(Object key){
   if(draft){notice="请先完成或取消当前草稿";return;}
   var row=new Slot(key,true);
   if(!row.current()){notice="规则已变更，请重新选择该行";return;}
   reset();
   editRow=row;draft=true;whole=row.group();
   from=row.state();to=row.original;
 }
 static boolean saveEdit(){
   var row=editRow;
   if(row==null||!row.current()){notice="原规则已变更，请取消后重新编辑";return false;}
   if(from==null||to==null||from.method_26215()||to.method_26215()){
     notice="请选取两个非空气方块";return false;
   }
   // All checks precede mutation. An edit never reuses addRule's overwrite behavior.
   var block=from.method_26204();
   Object next=whole?block:from;
   if(!next.equals(row.key)&&(whole?general.containsKey(block):exact.containsKey(from))){
     notice="同类型的来源规则已存在，请修改来源或取消。原规则未变";return false;
   }
   if(whole==row.group()){
     if(whole)revise(general,(class_2248)row.key,block);
     else revise(exact,(class_2680)row.key,from);
   }else if(row.group())general.remove(row.key);
   else exact.remove(row.key);
   if(whole)general.put(block,to);else exact.put(from,to);
   reset();return true;
 }
 private static boolean supported(CustomBlockState c){
   return (Object)c instanceof class_2680 state&&!state.method_26215();
 }
 private static void accept(Slot slot,CustomBlockState c){
   if(supported(c))slot.set((class_2680)(Object)c);
   else notice="仅支持可保存的非空气方块状态";
 }
 private static void properties(Slot slot,class_2680 state){
   if(slot.source&&slot.group()){
     notice="整类来源匹配所有属性。指定来源属性请用完整状态规则。";return;
   }
   editing=slot;
   editor=new BlockStateWidget((CustomBlockState)(Object)state);
   editor.allowRandomProperties=false;
   openPopup(PROPS);
 }
 private static void icon(Slot slot,int size){
   var state=slot.state();
   pushID(slot.source?1:2);
   var custom=(CustomBlockState)(Object)state;
   int click=state==null?(button("+",size,size)?1:0):
     ImGuiHelper.blockStateButtonLeftOrRightClick(custom,getID("block"),size);
   boolean middle=isItemClicked(2),hover=isItemHovered();
   var drop=state==null?ImGuiHelper.blockStateDragDropTarget():ImGuiHelper.blockStateDragDrop(custom);
   if(hover)setTooltip((state==null?"选择方块":slot.source&&slot.group()?Presets.key(state.method_26204())+" [任意状态]":Presets.encode(state))+
     "\n左键选择 · 中键取当前方块 · 拖入方块"+(state==null||slot.source&&slot.group()?"":"\n右键编辑属性"));
   if(drop!=null)pending=()->accept(slot,drop);
   else if(middle)pending=()->slot.set(Tool.getActiveBlock());
   else if((click&2)!=0)pending=()->properties(slot,state);
   else if((click&1)!=0)request=slot;
   popID();
 }
 private static void popups(){
   if(request!=null){
     picking=request;request=null;
     picker=new SelectBlockWidget(false);
     picker.setFilter(ReplacePanel::supported);
     picker.open();
   }
   if(picking!=null){
     var viewport=getMainViewport();
     setNextWindowPos(viewport.getCenterX(),viewport.getCenterY(),8,0.5f,0.5f);
     picker.render(picking.source?"将":"替换为",EditorUI.getBlockList());
     var result=picker.getResultState();
     if(result!=null){accept(picking,result);picking=null;picker=null;}
     else if(!isPopupOpen("",imgui.moulberry92.flag.ImGuiPopupFlags.AnyPopupId)){
       picking=null;picker=null;
     }
   }
   if(editing!=null && !isPopupOpen(PROPS)){editing=null;editor=null;}
   if(editing!=null&&beginPopup(PROPS)){
     text(editing.source?"将":"替换为");
     if(editing.group())text("同名属性由来源值覆盖");
     if(editor.hasEditableProperties())editor.renderPropertySettings("nat",true);
     else textDisabled("没有可编辑的属性");
     if(button("应用")){accept(editing,editor.getBlockState());closeCurrentPopup();}
     sameLine();if(button("取消"))closeCurrentPopup();
     endPopup();
   }
 }
 private static void label(Slot slot){
   var s=slot.state();
   if(s==null){textDisabled(slot.source?"将":"替换为");return;}
   String id=Presets.key(s.method_26204());
   String name=id.startsWith("minecraft:")?id.substring(10):id;
   float space=getContentRegionAvailX(),width=calcTextSizeX(name);
   if(width>space)name=name.substring(0,Math.max(1,(int)(name.length()*space/width)-2))+"…";
   text(name);
   if(isItemHovered())setTooltip(slot.source&&slot.group()?id+" [任意状态]":Presets.encode(s));
 }
 private static void pair(Object key,int size){
   var left=new Slot(key,true);var right=new Slot(key,false);
   tableSetColumnIndex(1);icon(left,size);
   tableSetColumnIndex(2);label(left);
   tableSetColumnIndex(3);text("→");
   tableSetColumnIndex(4);icon(right,size);
   tableSetColumnIndex(5);label(right);
 }
 private static int columns(String id){
   int size=(int)(30*EditorUI.getUiScale());
   if(!beginTable(id,7))return 0;
   tableSetupColumn("排序",WidthFixed,getFontSize()*1.5f);
   tableSetupColumn("来源",WidthFixed,size);
   tableSetupColumn("来源ID",WidthStretch);
   tableSetupColumn("到",WidthFixed,getFontSize()*1.2f);
   tableSetupColumn("目标",WidthFixed,size);
   tableSetupColumn("目标ID",WidthStretch);
   tableSetupColumn("操作",WidthFixed,calcTextSizeX("编辑×")+getStyle().getFramePaddingX()*4+getStyle().getItemSpacingX());
   return size;
 }
 private static <K> void rows(Map<K,class_2680> map,String title,String type,Class<K> cls){
   if(map.isEmpty())return;
   text(title+" ("+map.size()+")");
   int size=columns(type);if(size==0)return;
   int i=0;
   for(K key:map.keySet()){
     pushID(i++);tableNextRow();tableSetColumnIndex(0);
     button("=",getFontSize()*1.5f,size);
     if(isItemHovered())setTooltip("拖到同组另一行的 = 调整顺序，不改变匹配优先级");
     if(beginDragDropSource()){
       setDragDropPayload(type,key);text(Presets.key(new Slot(key,true).state().method_26204()));endDragDropSource();
     }
     if(beginDragDropTarget()){
       Object payload=acceptDragDropPayload(type);
       K src=cls.isInstance(payload)?cls.cast(payload):null;
       if(src!=null)pending=()->move(map,src,key);
       endDragDropTarget();
     }
     pair(key,size);
     tableSetColumnIndex(6);
     if(smallButton("编辑"))pending=()->beginEdit(key);
     if(isItemHovered())setTooltip("修改匹配类型、来源和目标");
     sameLine();if(smallButton("×"))pending=()->map.remove(key);
     popID();
   }
   endTable();
 }
 static void reset(){
   from=to=null;whole=false;editRow=null;picking=editing=request=null;picker=null;editor=null;draft=false;notice="";pending=null;
 }
 static void render(){
   separator();pushID("niuma_replace");
   Presets.panel();
   text("替换列表");
   if(checkbox("保留状态",copy)){copy=!copy;if(!copy&&editRow==null)whole=false;}
   sameLine();textDisabled("(?)");if(isItemHovered())setTooltip(HELP);
   if(editRow==null){
     rows(exact,"完整状态 · 优先","NAT_EXACT",class_2680.class);
     rows(general,copy?"整类方块":"整类方块 · 已停用","NAT_GROUP",class_2248.class);
     if(exact.isEmpty()&&(!copy||general.isEmpty()))textDisabled("没有启用的规则，笔刷暂停");
   }
   if(!draft){
     boolean add=button("+ 添加...",-1,0);
     boolean pick=isItemClicked(2);
     var dropped=ImGuiHelper.blockStateDragDropTarget();
     if(add||dropped!=null||pick){
       draft=true;from=to=null;notice="";
       var slot=new Slot(null,true);
       if(dropped!=null)accept(slot,dropped);else if(pick)slot.set(Tool.getActiveBlock());else request=slot;
     }
   }else{
     if(editRow!=null)text("编辑规则");
     if(copy||editRow!=null){
       if(radioButton("完整状态",!whole))whole=false;
       sameLine();if(radioButton("整类方块",whole))whole=true;
     }else textDisabled("完整状态");
     int size=columns("draft");
     if(size>0){tableNextRow();pair(null,size);endTable();}
     if(editRow!=null){
       if(whole){
         textWrapped("匹配来源的全部状态，保存后不保留来源属性条件。");
         if(!copy)textWrapped("整类规则已停用。启用“保留状态”后生效。");
       }else{
         textWrapped("仅匹配所选属性。右键左侧图标可修改来源属性。");
         textWrapped(Presets.encode(from));
       }
       if(button("保存修改"))saveEdit();
     }else{
       boolean exists=from!=null&&(whole?general.containsKey(from.method_26204()):exact.containsKey(from));
       if(button(exists?"更新同来源规则":"添加规则")){
         if(addRule())reset();else notice="请选取两个非空气方块";
       }
     }
     sameLine();if(button("取消"))reset();
   }
   if(pending!=null){var op=pending;pending=null;op.run();}
   popups();
   if(!notice.isEmpty())textWrapped(notice);
   popID();separator();
 }
}

