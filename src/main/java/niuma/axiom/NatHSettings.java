package niuma.axiom;

import java.util.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.StringReader;
import java.io.IOException;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;

/** P1 settings contain only reusable values. Picks belong to one tool session. */
final class NatHSettings implements SettingsPart {
    enum Mode {
        OFF("关闭"), LINE("直线"), RADIAL("径向 · 水平面"), SPHERE("球形"), HEIGHT("高度"),
        BOTH("双向"), PATH("沿控制点路径"), CURVE("自定义曲线");
        final String label;
        Mode(String label) { this.label=label; }
    }
    record Knot(double x,double y) {}
    static final int LIMIT=32;
    static final List<Knot> LINEAR=List.of(new Knot(0,0),new Knot(1,1));

    record Config(Mode mode,boolean clamp,boolean reverse,double peak,List<Knot> curve) {
        Config {
            curve=List.copyOf(curve);
            require(mode!=null && peak>0 && peak<1,"双向峰值位置须在 0 和 1 之间");
            require(mode==Mode.BOTH || peak==.5,"仅双向模式可设峰值");
            require(mode==Mode.CURVE || curve.equals(LINEAR),"仅曲线模式可编辑曲线");
            require(mode!=Mode.OFF || !(clamp||reverse),"关闭时不能附带选项");
            require(curve.size()>=2 && curve.size()<=LIMIT,"曲线需要 2 至 32 个节点");
            double last=-1;
            for (var k:curve) {
                require(k.x()>last && k.x()>=0 && k.x()<=1 && k.y()>=0 && k.y()<=1,
                    "曲线横坐标须严格递增，横纵值均须在 0 到 1 之间");
                last=k.x();
            }
            require(curve.getFirst().x()==0 && last==1,"曲线横坐标须从 0 到 1");
        }
        Fragment fragment() {
            if (mode==Mode.OFF) return Fragment.off(Slot.H);
            var data=new TreeMap<String,String>();
            data.put("mode",mode.name());
            // The legacy wire value CLAMP means extending the endpoint value.
            if (!clamp) data.put("outside","CLAMP");
            if (reverse) data.put("reverse","true");
            if (mode==Mode.BOTH) data.put("peak",Double.toString(peak));
            if (mode==Mode.CURVE) {
                var a=new StringJoiner(",","[","]");
                for (var k:curve) a.add("["+k.x()+","+k.y()+"]");
                data.put("curve",a.toString());
            }
            return new Fragment(Slot.H,VERSION,data);
        }
    }

    private Config value=defaults(Mode.OFF);
    Config config(){return value;}
    static Config defaults(Mode m){return new Config(m,false,false,.5,LINEAR);}
    static Config switchMode(Config c,Mode m){
        return m==Mode.OFF?defaults(m):new Config(m,c.clamp(),c.reverse(),.5,LINEAR);
    }
    public Fragment save(){return value.fragment();}
    public void validate(Fragment draft){parse(draft);}
    public void load(Fragment checked){value=parse(checked);}

    private static double number(JsonReader r) throws IOException {
        require(r.peek()==JsonToken.NUMBER,"曲线节点需要数字");
        return r.nextDouble();
    }
    static List<Knot> knots(String text) {
        require(text.length()<=4096,"曲线文本过长");
        var out=new ArrayList<Knot>();
        try (var r=new JsonReader(new StringReader(text))) {
            r.beginArray();
            while (r.hasNext()) {
                require(out.size()<LIMIT,"曲线最多 32 个节点");
                r.beginArray();
                out.add(new Knot(number(r),number(r)));
                r.endArray();
            }
            r.endArray();
            require(r.peek()==JsonToken.END_DOCUMENT,"曲线末尾有多余内容");
        } catch (IOException|IllegalStateException|NumberFormatException e) {
            throw new IllegalArgumentException("曲线格式应为一组 [位置,输出] 数值对",e);
        }
        return List.copyOf(out);
    }
    static Config parse(Fragment f) {
        if (f==null) return defaults(Mode.OFF);
        require(f.slot()==Slot.H && f.version()==VERSION,"需要渐变片段第 1 版");
        var data=f.fields();
        if (data.isEmpty()) return defaults(Mode.OFF);
        require(data.size()<=4 && Set.of("mode","reverse","outside","peak","curve").containsAll(data.keySet()),
            "渐变片段有未知或冲突的字段");
        Mode mode;
        try { mode=Mode.valueOf(data.getOrDefault("mode","")); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("缺少渐变方式或方式无效"); }
        require(mode!=Mode.OFF,"关闭渐变请使用空片段");
        String reverse=data.getOrDefault("reverse","false"), outside=data.getOrDefault("outside","SKIP");
        require(reverse.equals("true")||reverse.equals("false"),"反向开关无效");
        require(outside.equals("SKIP")||outside.equals("CLAMP"),"端点外策略无效");
        require(!data.containsKey("peak")||mode==Mode.BOTH,"峰值仅用于双向渐变");
        require(!data.containsKey("curve")||mode==Mode.CURVE,"曲线节点与渐变方式冲突");
        String raw=data.getOrDefault("peak","0.5");
        require(raw.length()<=32 && raw.matches("0(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|[1-9][0-9]*(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"),
            "峰值位置须为小数");
        return new Config(mode,outside.equals("SKIP"),Boolean.parseBoolean(reverse),
            Double.parseDouble(raw),data.containsKey("curve")?knots(data.get("curve")):LINEAR);
    }
}
