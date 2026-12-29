package niuma.axiom;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;

/** Local NSG1 adapter for 90. Reuse the strict NSS1 codec without touching its body, tag or directory. */
final class NatHPresets {
    static final String DATA="NiumaStateGradientData";
    private static final String HEADER="NSG1\n";
    // V1 stored unused smoothing defaults. V2 had no choice of plane.
    private static final int DOCUMENT_VERSION=4;
    static void modifiers(SmoothSettings s,boolean add,boolean remove){
        var flags=new NatModifiers(Direction.BOTH,add,remove);
        s.options=new Options(flags.vertical()?Map.of(Slot.B,flags.save()):Map.of());
    }
    private static SmoothSettings settings(SmoothPresets.FileData base,int version){
        require(base.brush().equals(UNUSED),"渐变预设不能修改笔刷");
        var s=base.settings();
        if(version==1){s.edge=false;s.radius=1;s.selectOffset(SmoothSettings.Offset.OFF);}
        s.convertHeight=true;
        return s;
    }
    // NSS1 requires a brush for schema validation. Gradient never applies these placeholder fields.
    private static final SmoothPresets.Brush UNUSED=new SmoothPresets.Brush("Sphere",1,5,0,0);
    private record Part(String slot,int version,TreeMap<String,String> fields) {}
    private record Document(int version,String nss1,Part h) {}
    private record External(int version,String nss1,Part h,boolean edgeXZ) {}
    private record Vertical(int version,String nss1,Part h,boolean edgeXZ,boolean add,boolean remove) {}
    private record WithoutH(int version,String nss1) {}
    record Loaded(SmoothSettings settings,Fragment h) {}
    static String encode(SmoothSettings base,Fragment f){
        var checked=NatHSettings.parse(f).fragment();
        var part=new Part("H",VERSION,new TreeMap<>(checked.fields()));
        var flags=NatModifiers.of(base.options.get(Slot.B));
        String body=SmoothPresets.encodeLegacy(base,UNUSED);
        // Keep writing v3 when no vertical settings need to be saved.
        String text=HEADER+SmoothPresets.JSON.toJson(flags.vertical()?
            new Vertical(DOCUMENT_VERSION,body,part,base.edgeXZ,flags.add(),flags.remove()):
            new External(3,body,part,base.edgeXZ));
        require(text.getBytes(UTF_8).length<=SmoothPresets.MAX,"渐变预设超过 4 MiB");
        return text;
    }
    static Loaded decode(String text){
        require(text!=null && text.startsWith(HEADER) && text.length()<=SmoothPresets.MAX
                && text.getBytes(UTF_8).length<=SmoothPresets.MAX,"需要 4 MiB 内的渐变预设");
        try {
            String body=text.substring(HEADER.length());
            Document doc=SmoothPresets.JSON.fromJson(body,Document.class);
            if (doc!=null && doc.version()==VERSION && doc.h()==null
                    && SmoothPresets.JSON.toJson(new WithoutH(VERSION,doc.nss1())).equals(body)) {
                var base=SmoothPresets.decodeLegacy(doc.nss1());
                return new Loaded(settings(base,1),Fragment.off(Slot.H));
            }
            require(doc!=null && doc.version()>=1 && doc.version()<=DOCUMENT_VERSION && doc.h()!=null
                    && "H".equals(doc.h().slot()) && doc.h().fields()!=null,"渐变预设版本、归属或字段错误");
            Vertical changes=doc.version()==DOCUMENT_VERSION?SmoothPresets.JSON.fromJson(body,Vertical.class):null;
            External ext=doc.version()==3?SmoothPresets.JSON.fromJson(body,External.class):null;
            require(SmoothPresets.JSON.toJson(changes!=null?changes:ext==null?doc:ext).equals(body),"渐变预设格式不匹配");
            var part=new Fragment(Slot.H,doc.h().version(),doc.h().fields());
            NatHSettings.parse(part);
            var base=SmoothPresets.decodeLegacy(doc.nss1());
            var loaded=settings(base,doc.version());
            loaded.edgeXZ=changes!=null?changes.edgeXZ():ext!=null&&ext.edgeXZ();
            if(changes!=null)modifiers(loaded,changes.add(),changes.remove());
            return new Loaded(loaded,part);
        } catch (IllegalArgumentException ex) {throw ex;}
        catch (RuntimeException|StackOverflowError ex) {throw new IllegalArgumentException("渐变预设损坏或有重复字段",ex);}
    }
    static void write(class_2487 tag,SmoothSettings base,Fragment f){
        tag.method_10570(DATA,encode(base,f).getBytes(UTF_8));
    }
    static Loaded read(class_2487 tag){
        byte[] data=tag.method_10547(DATA);
        require(data.length>0 && data.length<=SmoothPresets.MAX,"没有有效的渐变设置");
        String text=new String(data,UTF_8);
        require(Arrays.equals(data,text.getBytes(UTF_8)),"渐变预设编码错误");
        return decode(text);
    }

    private final Path root;
    private List<Path> files=List.of();
    NatHPresets(Path root){this.root=root;}
    List<Path> files(){return files;}
    void refresh() throws IOException {
        if (!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)){files=List.of();return;}
        try (var entries=Files.list(root)) {
            files=entries.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)
                    && p.getFileName().toString().endsWith(".nbt")).sorted(Comparator.reverseOrder()).toList();
        }
    }
    Loaded open(Path file) throws IOException {
        require(files.contains(file) && root.equals(file.getParent()) && !Files.isSymbolicLink(root)
            && Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
            && Files.size(file)<=SmoothPresets.MAX+65536,"预设已变更或过大，请刷新列表");
        var doc=class_2507.method_30613(file,class_2505.method_53899(2L*SmoothPresets.MAX));
        require(!doc.method_10558("Name").isBlank() && doc.method_10545("Settings"),"渐变预设缺少名称或设置");
        return read(doc.method_10562("Settings"));
    }
    void save(String name,SmoothSettings base,Fragment fragment) throws IOException {
        name=name.strip();
        require(name.matches("[\\p{L}\\p{N}_ -]{1,40}"),"名称限 1 至 40 个汉字、字母、数字、空格、下划线或横线");
        var tag=new class_2487();
        write(tag,base,fragment);read(tag);
        var doc=new class_2487();
        doc.method_10582("Name",name);doc.method_10582("Version","NSG1");
        doc.method_10566("Settings",tag);
        Files.createDirectories(root);
        require(!Files.isSymbolicLink(root),"预设目录不能是符号链接");
        var file=root.resolve(System.currentTimeMillis()+"-"+name+".nbt");
        try (var out=Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)){
            class_2507.method_10634(doc,out);
        }
        refresh();
    }
}
