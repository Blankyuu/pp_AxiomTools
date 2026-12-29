package niuma.axiom;

import com.google.gson.stream.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;

/** One schema per editor. Store physical values, never row indices or anchor positions. */
final class NatBSettings implements SettingsPart {
    enum Mode { NORMAL, FIXED, EXCLUDED }
    record Rule(Direction direction, Map<Map<String,String>,Mode> states) {
        Rule { states=Map.copyOf(states); }
        Mode mode(Map<String,String> values) { return states.getOrDefault(values,Mode.NORMAL); }
    }
    static final Rule DEFAULT=new Rule(Direction.BOTH,Map.of());
    private static final int LIMIT=4*1024*1024;
    private final Map<String,Key> schema=new LinkedHashMap<>();
    private Map<String,Rule> rules=Map.of();
    private List<Key> planned;
    private Fragment saved=Fragment.off(Slot.B);

    NatBSettings(List<Key> keys) {
        for(Key k:keys) {
            require(k.direction()==Direction.BOTH,"请在应用单向设置前传入双向键");
            require(schema.put(k.id(),k)==null,"状态键重复");
        }
        planned=List.copyOf(keys);
    }
    List<Key> keys(){return planned;}
    Rule rule(String id){return rules.getOrDefault(id,DEFAULT);}
    public Fragment save(){return saved;}
    public void validate(Fragment draft){parse(draft);}

    public void load(Fragment draft) {
        var next=parse(draft);
        var result=new ArrayList<Key>();
        for(Key k:schema.values()) {
            Direction d=next.getOrDefault(k.id(),DEFAULT).direction();
            result.add(d==Direction.BOTH?k:new Key(k.id(),k.columns(),k.rows(),k.bool(),
                k.threshold(),k.height(),k.occurrence(),k.ring(),d));
        }
        planned=List.copyOf(result);
        rules=next;
        saved=draft;
    }

    // JSON tuples [key, direction, [[mode, {column:value, ...}], ...]].
    // Read in sequence so that duplicate keys cannot disappear into a JSON tree.
    private static String token(JsonReader in) throws IOException {
        require(in.peek()==JsonToken.STRING,"状态设置必须使用字符串");
        return in.nextString();
    }
    private static void size(String s) {
        require(s.length()<=LIMIT && s.getBytes(StandardCharsets.UTF_8).length<=LIMIT,"状态规则超过 4 MiB");
    }
    private Map<String,Rule> parse(Fragment f) {
        require(f.slot()==Slot.B && f.version()==VERSION,"状态规则的归属或版本不符");
        if(f.fields().isEmpty())return Map.of();
        if(!f.fields().containsKey("rules")){
            var current=NatModifiers.of(f);
            var all=new LinkedHashMap<String,Rule>();
            for(var key:schema.values())all.put(key.id(),new Rule(current.direction(),Map.of()));
            return Map.copyOf(all);
        }
        require(f.fields().keySet().equals(Set.of("rules")),"状态规则含未知字段");
        String data=f.fields().get("rules");
        size(data);
        var next=new HashMap<String,Rule>();
        try(var in=new JsonReader(new StringReader(data))) {
            in.beginArray();
            while(in.hasNext()) {
                in.beginArray();
                String id=token(in);
                Key k=schema.get(id);
                require(k!=null && !next.containsKey(id),"状态键缺失或重复");
                String dir=token(in);
                require(Set.of("BOTH","UP","DOWN").contains(dir),"未知的单向限制");
                Direction direction=Direction.valueOf(dir);
                require(!k.ring() || direction==Direction.BOTH,"循环列表不能使用单向限制");
                var states=new HashMap<Map<String,String>,Mode>();
                in.beginArray();
                while(in.hasNext()) {
                    in.beginArray();
                    String mode=token(in);
                    require(mode.equals("FIXED") || mode.equals("EXCLUDED"),"未知的状态处理方式");
                    var row=new HashMap<String,String>();
                    in.beginObject();
                    while(in.hasNext()) {
                        require(row.put(in.nextName(),token(in))==null,"状态列重复");
                    }
                    in.endObject();
                    in.endArray();
                    require(states.put(Map.copyOf(row),Mode.valueOf(mode))==null,"同一物理状态重复或冲突");
                    require(states.size()<=k.rows().size(),"状态数量超出列表");
                }
                in.endArray();
                in.endArray();
                if(!states.isEmpty()) {
                    var missing=new HashSet<>(states.keySet());
                    for(Row row:k.rows())missing.remove(row.values());
                    require(missing.isEmpty(),"固定或排除的状态已不在当前列表中");
                }
                next.put(id,new Rule(direction,states));
            }
            in.endArray();
            require(in.peek()==JsonToken.END_DOCUMENT,"状态规则含多余数据");
        } catch(IOException | IllegalStateException ex) {
            throw new IllegalArgumentException("状态规则格式无效，请检查键、方向和状态行",ex);
        }
        return Map.copyOf(next);
    }

    /** Produce a proposal only. Commit after the host validates all fragments. */
    Fragment propose(String id,Direction direction,Map<Map<String,String>,Mode> states) {
        require(schema.containsKey(id),"状态键已失效");
        var next=new TreeMap<>(rules);
        var rule=new Rule(direction,states);
        if(rule.equals(DEFAULT))next.remove(id);else next.put(id,rule);
        if(next.isEmpty())return Fragment.off(Slot.B);
        var buffer=new StringWriter();
        try(var out=new JsonWriter(buffer)) {
            out.beginArray();
            for(var e:next.entrySet()) {
                var r=e.getValue();
                Key k=schema.get(e.getKey());
                out.beginArray().value(k.id()).value(r.direction().name()).beginArray();
                var remaining=new HashMap<>(r.states());
                if(!remaining.isEmpty())for(Row row:k.rows()) {
                    var mode=remaining.remove(row.values());
                    if(mode==null)continue;
                    out.beginArray().value(mode.name()).beginObject();
                    for(String col:k.columns())out.name(col).value(row.values().get(col));
                    out.endObject().endArray();
                    require(buffer.getBuffer().length()<=LIMIT,"状态规则过长");
                }
                require(remaining.isEmpty(),"固定或排除的状态已不在当前列表中");
                out.endArray().endArray();
            }
            out.endArray();
        } catch(IOException e) {throw new IllegalStateException("状态规则编码失败",e);}
        var result=new Fragment(Slot.B,VERSION,Map.of("rules",buffer.toString()));
        validate(result);
        return result;
    }
}
