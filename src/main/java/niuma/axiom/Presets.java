package niuma.axiom;
import java.nio.file.*;
import java.util.*;
import net.minecraft.*;
import static imgui.moulberry92.ImGui.*;
import imgui.moulberry92.type.ImString;
import static niuma.axiom.Replace.*;
public final class Presets {
 static Path root=Path.of("config","niuma_axiom_tools","presets");
 static List<Path> files=List.of();
 static ImString title;
 static boolean started;
 static String status="";
 static String key(class_2248 b){return class_7923.field_41175.method_10221(b).toString();}
 static String encode(class_2680 s){
  var text=new StringBuilder(key(s.method_26204()));
  for(var e:s.method_11656().entrySet())text.append(';').append(e.getKey().method_11899()).append('=').append(e.getKey().method_11901(e.getValue()));
  return text.toString();
 }
 static class_2248 block(String name){
  var id=class_2960.method_60654(name);
  var reg=class_7923.field_41175;
  if(!reg.method_10250(id))throw new IllegalArgumentException("缺少方块 "+name);
  return (class_2248)reg.method_10223(id);
 }
 static class_2680 decode(String text){
  var parts=text.split(";",-1);
  var s=block(parts[0]).method_9564();
  Map<String,class_2769> keys=new HashMap<>();
  for(var p:s.method_11656().keySet())keys.put(p.method_11899(),p);
  for(int i=1;i<parts.length;i++){
   var pair=parts[i].split("=",-1);var p=keys.remove(pair[0]);
   if(pair.length!=2||p==null)throw new IllegalArgumentException();
   s=(class_2680)s.method_11657(p,p.method_11900(pair[1]).orElseThrow());
  }
  if(s.method_26215()||!keys.isEmpty())throw new IllegalArgumentException();
  return s;
 }
 static String dump(){
  StringBuilder b=new StringBuilder("NAT1\t"+copy+"\n");
  exact.forEach((s,t)->b.append("E\t"+encode(s)+"\t"+encode(t)+"\n"));
  general.forEach((s,t)->b.append("G\t"+key(s)+"\t"+encode(t)+"\n"));
  return b.toString();
 }
 static void load(String data){
  if(data==null||data.length()>1048576)throw new IllegalArgumentException();
  var lines=data.lines().iterator();var header=lines.next();
  if(!header.matches("NAT1\\t(true|false)"))throw new IllegalArgumentException();
  var e=new LinkedHashMap<class_2680,class_2680>();var g=new LinkedHashMap<class_2248,class_2680>();
  while(lines.hasNext()){
   var parts=lines.next().split("\t",-1);
   if(parts.length!=3)throw new IllegalArgumentException();
   var dst=decode(parts[2]);
   switch(parts[0]){
    case "E" -> {if(e.put(decode(parts[1]),dst)!=null)throw new IllegalArgumentException();}
    case "G" -> {var src=block(parts[1]);if(src.method_9564().method_26215()||g.put(src,dst)!=null)throw new IllegalArgumentException();}
    default -> throw new IllegalArgumentException();
   }
  }
  exact.clear();exact.putAll(e);general.clear();general.putAll(g);copy=header.endsWith("true");whole=false;from=to=null;ReplacePanel.reset();
 }
 static void scan()throws Exception{
  if(!Files.isDirectory(root)){files=List.of();return;}
  try(var s=Files.list(root)){files=s.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)&&p.toString().endsWith(".nat")).sorted(Comparator.reverseOrder()).toList();}
 }
 static void open(Path p)throws Exception{
  if(Files.isSymbolicLink(p)||Files.size(p)>4194304)throw new IllegalArgumentException();
  load(Files.readString(p));status="已加载 "+p.getFileName();
 }
 static void save(String label)throws Exception{
  if(!label.matches("[\\p{L}\\p{N}_-]{1,40}"))throw new IllegalArgumentException("名称限字母、汉字、数字、横线和下划线");
  Files.createDirectories(root);var p=root.resolve(System.currentTimeMillis()+"-"+label+".nat");
  String data=dump();if(data.length()>1048576)throw new IllegalArgumentException();
  Files.writeString(p,data,StandardOpenOption.CREATE_NEW);scan();status="已保存 "+label;
 }
 static void init(){
  if(started)return;
  started=true;
  try{scan();if(!files.isEmpty())open(files.getFirst());}catch(Exception ex){status="预设加载失败，检查方块及属性";}
 }
 static void panel(){
  init();
  if(title==null)title=new ImString("默认",160);
  if(treeNode("替换预设")){
   try{
    inputText("名称",title);
    if(button("+##replace_save"))save(title.get());
    if(isItemHovered())setTooltip("另存预设");
    sameLine();if(button("刷新"))scan();
    if(button("复制到剪贴板")){setClipboardText(dump());status="已复制";}
    sameLine();if(button("从剪贴板导入")){load(getClipboardText());status="已导入，保存后下次生效";}
    for(var p:files)if(smallButton(p.getFileName().toString()))open(p);
   }catch(Exception ex){status="操作失败，请检查名称、方块和状态";}
   treePop();
  }
  if(!status.isEmpty())textWrapped(status);
 }
}

