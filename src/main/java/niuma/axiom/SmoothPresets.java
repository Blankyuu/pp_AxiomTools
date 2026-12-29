package niuma.axiom;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import net.minecraft.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import com.moulberry.axiom.Axiom;
import static niuma.axiom.SmoothSettings.*;
import static niuma.axiom.ParallelApi.*;

/** Immutable revisions in a dedicated directory. No native global mask or NAT1 I/O. */
final class SmoothPresets {
 static final Gson JSON=new GsonBuilder().serializeNulls().disableHtmlEscaping().create();
 static final String HEADER="NSS1\n";
 static final int MAX=4*1024*1024;
 static final Set<String> SHAPES=Set.of("Sphere","Cube","Octahedron","Cylinder","Ellipsoid","Cuboid","Capsule","Bicone");
 record Brush(String shape,int radius,int height,float rounding,int direction){
  static Brush from(class_2487 n){
   return new Brush(n.method_10558("BrushShape"),n.method_10550("BrushRadius"),
     n.method_10545("BrushHeight")?n.method_10550("BrushHeight"):5,
     n.method_10583("ConeRounding"),n.method_10550("ConeDirection"));
  }
  class_2487 toTag(){
   require(SHAPES.contains(shape)&&radius>=0&&radius<=50&&height>=0&&height<=50&&
    rounding>=0&&rounding<=1&&direction>=0&&direction<=2,"笔刷参数无效");
   var n=new class_2487();write(n);return n;
  }
  void write(class_2487 n){
   n.method_10582("BrushShape",shape);n.method_10569("BrushRadius",radius);
   n.method_10569("BrushHeight",height);n.method_10548("ConeRounding",rounding);n.method_10569("ConeDirection",direction);
  }
 }
 record FileData(SmoothSettings settings,Map<String,Map<String,List<String>>> schema,Brush brush){}
 private record Scaled(FileData data,boolean proportional){}
 private static final String EXT="NSS2\n";
 private record Part(String slot,int version,TreeMap<String,String> fields){}
 private record Document(int version,String nss1,List<Part> parts){}
 private record NoParts(int version,String nss1){}

 static String encode(SmoothSettings s,Brush brush){
  String body=encodeLegacy(s,brush);
  if(s.options.fragments().isEmpty())return body;
  NatOptions.validate(s);
  var parts=new ArrayList<Part>();
  for(var slot:Slot.values()){
   Fragment f=s.options.get(slot);
   if(!f.fields().isEmpty())parts.add(new Part(slot.name(),VERSION,new TreeMap<>(f.fields())));
  }
  if(parts.isEmpty())return body;
  String full=EXT+JSON.toJson(new Document(VERSION,body,parts));
  require(full.getBytes(UTF_8).length<=MAX,"平滑预设超过 4 MiB，请缩短状态列表或绑定组");
  return full;
 }
 static String encodeLegacy(SmoothSettings s,Brush brush){
  s.validate();brush.toTag();
  var payload=new FileData(s,s.catalog.schema,brush);
  String data=HEADER+JSON.toJson(s.cross&&s.proportional?new Scaled(payload,true):payload);
  require(data.getBytes(UTF_8).length<=MAX,"预设超过 4 MiB");
  return data;
 }
 static FileData decode(String raw){
  if(raw!=null&&raw.startsWith(HEADER))return decodeLegacy(raw);
  require(raw!=null&&raw.startsWith(EXT)&&raw.length()<=MAX&&raw.getBytes(UTF_8).length<=MAX,
          "需要 4 MiB 内的 NSS1 或 NSS2 平滑预设");
  try{
   String body=raw.substring(EXT.length());
   var doc=JSON.fromJson(body,Document.class);
   require(doc!=null&&doc.version==VERSION,"不支持的平滑预设版本");
   // Re-encode the typed structure before a Map can hide repeated keys, unknown
   // fields or invalid scalar types. An omitted slot explicitly means disabled.
   if(doc.parts==null&&JSON.toJson(new NoParts(VERSION,doc.nss1)).equals(body))return decodeLegacy(doc.nss1);
   require(doc.parts!=null&&doc.parts.size()<=7&&JSON.toJson(doc).equals(body),
           "平滑预设含重复、非规范或未知字段");
   var data=decodeLegacy(doc.nss1);
   var fragments=new EnumMap<Slot,Fragment>(Slot.class);
   for(var p:doc.parts){
    require(p!=null&&p.slot!=null&&p.slot.matches("[A-G]")&&p.fields!=null,"平滑预设只接受 A 至 G 的设置");
    Slot slot=Slot.valueOf(p.slot);
    require(fragments.put(slot,new Fragment(slot,p.version,p.fields))==null,"平滑预设中的设置重复");
   }
   fragments.values().removeIf(f->f.fields().isEmpty());
   data.settings.options=new Options(fragments);
   NatOptions.validate(data.settings);
   return data;
  }catch(IllegalArgumentException ex){throw ex;}
   catch(RuntimeException|StackOverflowError ex){throw new IllegalArgumentException("平滑预设损坏或有重复字段",ex);}
 }
 static FileData decodeLegacy(String raw){
  require(raw!=null&&raw.length()<=MAX&&raw.startsWith(HEADER)&&raw.getBytes(UTF_8).length<=MAX,"需要 NSS1 状态平滑预设");
  try{
   String body=raw.substring(HEADER.length());
   boolean scaled=body.startsWith("{\"data\":");
   var data=scaled?JSON.fromJson(body,Scaled.class).data():JSON.fromJson(body,FileData.class);
   // Reject missing fields, unknown fields and coercions before changing the panel.
   require(data!=null&&JSON.toJson(scaled?new Scaled(data,true):data).equals(body),"预设损坏、字段缺失或格式不匹配");
   data.brush.toTag();
   var s=data.settings;
   require(!scaled||s.cross,"比例匹配需要跨方块类型");
   s.proportional=scaled;
   s.catalog=new Catalog(s.targets,s.cross);
   require(s.catalog.schema.equals(data.schema),"方块属性或合法值已变化，请检查模组版本");
   s.validate();return data;
  }catch(IllegalArgumentException e){throw e;}
   catch(RuntimeException|StackOverflowError e){throw new IllegalArgumentException("预设损坏或方块状态错误",e);}
 }
 // One settings codec serves both Tool.writeSettings and the native .nbt preset.
 // A byte array avoids the NBT string limit for long lists of weighted states.
 private static final String DATA="NiumaStateSmoothData",LEGACY="NiumaStateSmooth";
 static void write(class_2487 tag,SmoothSettings s,Brush brush){
  byte[] bytes=encode(s,brush).getBytes(UTF_8);
  brush.write(tag);tag.method_10570(DATA,bytes);
 }
 static boolean hasSettings(class_2487 tag){return tag.method_10545(DATA)||tag.method_10545(LEGACY);}
 static FileData read(class_2487 tag){
  if(!tag.method_10545(DATA))return decode(tag.method_10558(LEGACY));
  byte[] bytes=tag.method_10547(DATA);
  require(bytes.length>0&&bytes.length<=MAX,"状态平滑预设缺失或过大");
  String raw=new String(bytes,UTF_8);
  require(Arrays.equals(bytes,raw.getBytes(UTF_8)),"预设不是有效 UTF-8");
  var data=decode(raw);
  require(data.brush.equals(Brush.from(tag)),"预设内的笔刷数据不一致");
  return data;
 }
 final Path root,legacy;
 List<Path> files=List.of();
 SmoothPresets(){
  this(Axiom.getInstance().getConfigDirectory().resolve("tool_presets").resolve(StateSmoothTool.ID),
   Path.of("config","niuma_axiom_tools","state_smooth_presets"));
 }
 SmoothPresets(Path root,Path legacy){this.root=root;this.legacy=legacy;}
 private static void collect(List<Path> found,Path dir,String extension)throws IOException{
  if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))return;
  try(var paths=Files.list(dir)){
   paths.filter(p->p.toString().endsWith(extension)&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
    .sorted(Comparator.reverseOrder()).forEach(found::add);
  }
 }
 void scan()throws IOException{
  var found=new ArrayList<Path>();
  collect(found,root,".nbt");collect(found,legacy,".nss");
  files=List.copyOf(found);
 }
 private void check(Path p)throws IOException{
  require(files.contains(p)&&!Files.isSymbolicLink(p.getParent())&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS),
   "文件已变更，请刷新预设");
 }
 FileData open(Path p)throws IOException{
  check(p);
  if(legacy.equals(p.getParent())){
   require(Files.size(p)<=MAX,"预设超过 4 MiB");return decode(Files.readString(p));
  }
  require(root.equals(p.getParent())&&Files.size(p)<=MAX+65536,"预设文件过大或路径无效");
  var doc=class_2507.method_30613(p,class_2505.method_53899(2L*MAX));
  require(!doc.method_10558("Name").isBlank()&&doc.method_10545("Settings"),"缺少 Axiom 预设名称或设置");
  return read(doc.method_10562("Settings"));
 }
 Path save(String name,SmoothSettings s,Brush brush)throws IOException{
  name=name.strip();
  require(name.matches("[\\p{L}\\p{N}_ -]{1,40}"),"名称限 1–40 个汉字、字母、数字、空格、下划线或横线");
  var settings=new class_2487();write(settings,s,brush);read(settings);
  var doc=new class_2487();
  doc.method_10582("Name",name);doc.method_10582("Version","pp_AxiomTools 1.0.10");
  doc.method_10566("Settings",settings);
  Files.createDirectories(root);
  require(!Files.isSymbolicLink(root),"预设目录不能是符号链接");
  Path file=root.resolve(System.currentTimeMillis()+"-"+name+".nbt");
  try(var stream=Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)){
   class_2507.method_10634(doc,stream);
  }
  scan();return file;
 }
 static String label(Path p){return p.getFileName().toString().replaceFirst("^\\d+-","").replaceFirst("\\.(nss|nbt)$","");}
 String[] choices(){
  var names=new ArrayList<>(List.of("默认","保存与管理…"));
  var counts=new HashMap<String,Integer>();
  for(var p:files){
   String label=label(p)+(legacy.equals(p.getParent())?" · 旧版":"");
   int index=counts.merge(label,1,Integer::sum);
   names.add(index==1?label:label+" · 历史 "+(index-1));
  }
  return names.toArray(String[]::new);
 }
 void archive(Path p)throws IOException{
  check(p);
  var dest=p.getParent().resolve("archive");Files.createDirectories(dest);
  require(!Files.isSymbolicLink(dest),"归档目录不能是符号链接");
  Files.move(p,dest.resolve(p.getFileName()));scan();
 }
}
