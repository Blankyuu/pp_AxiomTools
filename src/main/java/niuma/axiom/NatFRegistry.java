package niuma.axiom;

import java.util.*;
import net.minecraft.class_2248;
import net.minecraft.class_2680;
import net.minecraft.class_2769;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.*;

/** One client-thread adapter for one snapshot. No world reads or writes. */
final class NatFRegistry implements Legal {
    private final Thread owner = Thread.currentThread();
    final Map<String,Spec> selected;
    final List<Key> singles;
    final List<State> schemas=new ArrayList<>();
    private final Map<String,class_2248> blocks=new LinkedHashMap<>();
    private final Set<class_2248> known=Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<class_2248> ignored=Collections.newSetFromMap(new IdentityHashMap<>());
    private final boolean cross,proportional;
    private final Map<String,Set<String>> owners=new HashMap<>(),columns=new HashMap<>();
    private final Map<String,Map<String,Scale>> scales=new HashMap<>();
    private final Map<String,List<String>> reference=new HashMap<>();
    private final Map<String,Map<String,class_2769>> properties = new HashMap<>();

    NatFRegistry(SmoothSettings source) {
        var s = source.snapshot();
        cross=s.cross;proportional=cross&&s.proportional;
        var enabled = new LinkedHashMap<String,Spec>();
        var keys = new ArrayList<Key>();
        s.catalog.specs.forEach((id,spec) -> {
            Rule rule = s.rules.get(id);
            if (rule.enabled) {
                enabled.put(id,spec);
                keys.add(Key.single(spec,rule));
                owners.put(id,new HashSet<>());
                if(proportional&&spec.kind==Kind.INTEGER)reference.put(id,List.copyOf(spec.allowed));
            }
        });
        selected = Collections.unmodifiableMap(enabled);
        singles = List.copyOf(keys);
        s.catalog.blocks.forEach((id,block) -> {
            register(id,block);
            for(var spec:selected.values())if(spec.owners.containsKey(id))bind(id,spec,spec.owners.get(id));
        });
        checkLive();
    }

    // Runtime membership belongs to this stroke. Never mutate the panel's catalog or its preset schema.
    private void register(String id,class_2248 block){
        NatLimit.check(blocks.size()<4096,"实际匹配的方块类型超过 4096 种，请缩小范围");
        var props=new LinkedHashMap<String,class_2769>();
        for(var p:block.method_9564().method_11656().keySet())
            require(props.put(p.method_11899(),p)==null,"方块存在重名属性 "+id);
        properties.put(id,props);blocks.put(id,block);known.add(block);
        schemas.add(read(block.method_9564()));
    }
    private void bind(String id,Spec spec,List<String> domain){
        owners.get(spec.key).add(id);
        columns.computeIfAbsent(id,x->new HashSet<>()).add(spec.name);
        var ref=reference.get(spec.key);
        if(ref!=null&&!ref.equals(domain))
            scales.computeIfAbsent(id,x->new HashMap<>()).put(spec.name,new Scale(ref,domain));
    }
    boolean admit(class_2248 block){
        client();
        if(known.contains(block))return true;
        if(!cross||ignored.contains(block))return false;
        String id=Presets.key(block);
        if(Presets.block(id)!=block){ignored.add(block);return false;}
        var matches=new LinkedHashMap<Spec,List<String>>();
        for(var p:block.method_9564().method_11656().keySet()){
            String name=p.method_11899();
            Spec match=null;
            for(var s:selected.values()){
                if(!s.name.equals(name))continue;
                var original=s.properties.get(s.sources.getFirst());
                if(original.method_11902()!=p.method_11902()&&
                  !(s.kind==Kind.ENUM&&p.method_11902().isEnum()))continue;
                if(s.kind==Kind.OTHER && original.getClass()!=p.getClass())continue;
                if(original.method_11902()==p.method_11902()&&!SmoothSettings.Catalog.compatible(s,p))continue;
                if(match!=null){match=null;break;}
                match=s;
            }
            if(match==null)continue;
            var values=SmoothSettings.values(match.kind);
            boolean valid=true;
            for(Comparable v:p.method_11898()){
                String raw=p.method_11901(v);
                if(!v.equals(p.method_11900(raw).orElse(null))||
                    ((match.bool()||match.kind==Kind.INTEGER)&&!v.toString().equals(raw))||!values.add(raw)){
                    valid=false;break;
                }
            }
            if(!valid||values.isEmpty()||match.bool()&&values.size()!=2)continue;
            if(!(proportional&&match.kind==Kind.INTEGER)&&Collections.disjoint(values,match.allowed))continue;
            matches.put(match,List.copyOf(values));
        }
        if(matches.isEmpty()){ignored.add(block);return false;}
        register(id,block);
        matches.forEach((spec,domain)->bind(id,spec,domain));
        return true;
    }
    class_2248 block(String id){return blocks.get(id);}
    Set<String> owners(String key){return owners.get(key);}
    Set<String> columns(String id){return columns.getOrDefault(id,Set.of());}
    boolean owns(String key,String block){return owners.get(key).contains(block);}
    private record Scale(List<String> ref,List<String> actual){
        // Layer counts start at one. Zero-based states instead include both endpoints.
        static String convert(String value,List<String> from,List<String> to){
            int i=Collections.binarySearch(from,value,Comparator.comparingInt(Integer::parseInt));
            if(i<0)return value;
            int base=from.getFirst().equals("1")&&to.getFirst().equals("1")?1:0;
            double u=(i+base)/(double)Math.max(1,from.size()-1+base);
            int j=(int)Math.round(u*(to.size()-1+base))-base;
            return to.get(Math.clamp(j,0,to.size()-1));
        }
    }
    String readValue(String id,String name,String value){
        var scale=scales.getOrDefault(id,Map.of()).get(name);
        return scale==null?value:Scale.convert(value,scale.actual,scale.ref);
    }
    Row output(String id,Row row){
        var byName=scales.get(id);
        if(byName==null)return row;
        var values=new HashMap<>(row.values());
        values.replaceAll((name,v)->{
            var scale=byName.get(name);
            return scale==null?v:Scale.convert(v,scale.ref,scale.actual);
        });
        return new Row(values,row.weight());
    }

    private void client() {
        if (Thread.currentThread()!=owner) throw new IllegalStateException("请在客户端线程核对方块属性");
    }

    void checkLive() {
        client();
        blocks.forEach((id,b) -> require(Presets.block(id)==b,"方块已更换，请重新读取目标 "+id));
    }

    State read(class_2680 state) {
        client();
        var block = state.method_26204();
        String id = Presets.key(block);
        require(blocks.get(id)==block && !state.method_26215(),"方块未注册或不属于当前目标");
        var values = new LinkedHashMap<String,String>();
        state.method_11656().forEach((p,v) -> values.put(p.method_11899(),p.method_11901(v)));
        require(values.keySet().equals(properties.get(id).keySet()),"方块属性已变化 "+id);
        return new State(id,values);
    }

    // Keep the actual BlockState as the source when writing the final combined row.
    Optional<class_2680> apply(class_2680 source, Map<String,String> edits) {
        client();
        var block = source.method_26204();
        if (source.method_26215()) return Optional.empty();
        String id = Presets.key(block);
        var props = properties.get(id);
        if (props==null || blocks.get(id)!=block || !props.keySet().containsAll(edits.keySet()))
            return Optional.empty();
        var expected = new LinkedHashMap<>(source.method_11656());
        var pending = new LinkedHashMap<class_2769,Comparable>();
        var result = source;
        try {
            for (var e : props.entrySet()) {
                String raw = edits.get(e.getKey());
                if (raw==null && !edits.containsKey(e.getKey())) continue;
                if (raw==null) return Optional.empty();
                var p = e.getValue();
                var value = p.method_11900(raw).orElse(null);
                if (value==null || !raw.equals(p.method_11901(value))) return Optional.empty();
                if (!value.equals(expected.put(p,value))) pending.put(p,value);
            }
            // Some modded states reject an intermediate tuple. Defer that setter until
            // another requested property has progressed. Never invent a bridging value.
            while (!pending.isEmpty()) {
                int before = pending.size();
                for (var it=pending.entrySet().iterator();it.hasNext();) {
                    var entry = it.next();
                    try {
                        result = (class_2680)result.method_11657(entry.getKey(),entry.getValue());
                    } catch (IllegalArgumentException notYet) {
                        continue;
                    }
                    if (result==null || result.method_26204()!=block || result.method_26215()) return Optional.empty();
                    it.remove();
                }
                if (pending.size()==before) return Optional.empty();
            }
            if (result==null || result.method_26215() || result.method_26204()!=block ||
                !expected.equals(result.method_11656())) return Optional.empty();
            return Optional.of(result);
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    boolean singleAllowed(State state, Key key, Row row) {
        client();
        var spec = selected.get(key.id());
        if (spec==null || !owns(key.id(),state.block())) return false;
        var p = properties.get(state.block()).get(spec.name);
        String raw = row.values().get(spec.name);
        return p!=null && raw!=null && p.method_11900(raw)
                .filter(v -> p.method_11898().contains(v) && raw.equals(p.method_11901(v))).isPresent();
    }

    @Override public boolean accepts(State state, Map<String,String> completeRow) {
        client();
        var block = blocks.get(state.block());
        if (block==null || !properties.get(state.block()).keySet().equals(state.values().keySet())) return false;
        return apply(block.method_9564(),state.values()).flatMap(s -> apply(s,completeRow)).isPresent();
    }
}
