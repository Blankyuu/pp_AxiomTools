package niuma.axiom;

import java.util.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.*;
import static niuma.axiom.NatFSettings.*;

/** One prepared codec per stroke. The P1 plan is synchronous; prepare exposes the same work in slices. */
final class NatFBindings implements Bindings {
    private static final long LIMIT = 2_000_000;
    private final Map<String,Set<String>> owners;
    private final Map<String,String> catalogNames;
    private final NatFRegistry registry;
    private Map<String,NatFTable> tables = Map.of();
    private long mappedSlots;
    long mappedSlots() { return mappedSlots; }
    boolean enabled(Key key) { return tables.get(key.id()).enabled; }
    private Map<String,Map<String,String>> columnOwners = Map.of();
    String owner(String block, String column) {
        return columnOwners.getOrDefault(block,Map.of()).get(column);
    }

    /** With no catalog the caller must supply unambiguous, already type-checked single columns. */
    NatFBindings() { owners = Map.of(); catalogNames = null;registry=null; }
    NatFBindings(NatFRegistry registry) {
        this.registry=registry;
        var bySpec = new HashMap<String,Set<String>>();
        var names = new HashMap<String,String>();
        registry.selected.forEach((id,spec) -> {
            bySpec.put(id,Set.copyOf(registry.owners(id)));
            names.put(id,spec.name);
        });
        owners = Map.copyOf(bySpec);
        catalogNames = Map.copyOf(names);
    }

    @Override public List<Key> plan(List<Key> singles, Fragment settings, Legal legal, List<State> schemas) {
        return compile(singles,parse(settings),legal,schemas);
    }

    List<Key> compile(List<Key> singles, List<NatFGroup> groups, Legal legal, List<State> schemas) {
        try (var step = new NatFBuild(singles,groups,legal,schemas)) {
            var open = new Slice(Long.MAX_VALUE,() -> false,n -> {});
            while (!step.advance(open)) open.stop().check();
            return step.result();
        }
    }

    Step<List<Key>> prepare(List<Key> singles, Fragment settings, Legal legal, List<State> schemas) {
        return new NatFBuild(singles,parse(settings),legal,schemas);
    }

    /** Indices never get compacted for a block with holes. A repeated row has one read index
     * but each occurrence keeps its own candidate bit, output weight and sequence position. */
    private final class NatFTable {
        final Key key;
        final List<String> refs;
        final Map<Map<String,String>,Integer> index = new HashMap<>();
        final Map<String,BitSet> masks = new HashMap<>();
        final BitSet supported = new BitSet();
        boolean enabled;
        final boolean unrestricted;

        NatFTable(Key k, List<String> refs, boolean unrestricted) {
            this.key = k;
            this.refs = refs;
            this.unrestricted = unrestricted;
        }
        boolean group() { return refs.size()>1; }
        boolean allowed(String block, int i) {
            if (unrestricted) return true;
            BitSet mask = masks.get(block);
            return mask!=null && (!group() || mask.get(i));
        }
        boolean matches(Key k) {
            // E/B can decorate direction and ring without changing the sequence.
            return key==k || key.columns().equals(k.columns()) && key.occurrence()==k.occurrence()
                && key.rows().equals(k.rows());
        }
        Index read(State s) {
            if (s==null || !s.values().keySet().containsAll(key.columns())) return new Index(-1,"MISSING");
            if (!unrestricted && !masks.containsKey(s.block())) return new Index(-1,"F_INCOMPATIBLE");
            var current = new HashMap<String,String>();
            for (String name : key.columns()){
                String v=s.values().get(name);
                current.put(name,registry==null?v:registry.readValue(s.block(),name,v));
            }
            Integer i = index.get(current);
            if (i==null) return new Index(-1,"OMITTED");
            if (!allowed(s.block(),i)) return new Index(-1,"F_ILLEGAL_ROW");
            return new Index(i,"");
        }
        // A foreign value beyond the reference domain may be painted over,
        // but must not become a fictitious sample. Explicit omissions stay excluded.
        Index center(State s){
            var actual=read(s);
            if(actual.found()||registry==null||group()||!"OMITTED".equals(actual.reason()))return actual;
            var spec=registry.selected.get(key.id());
            String value=registry.readValue(s.block(),spec.name,s.values().get(spec.name));
            if(spec.allowed.contains(value))return actual;
            String ref=spec.allowed.first();
            if(spec.kind==Kind.INTEGER){
                int v=Integer.parseInt(value);
                if(v>=Integer.parseInt(spec.allowed.last()))ref=spec.allowed.last();
            }
            var i=index.get(Map.of(spec.name,ref));
            return i==null?actual:new Index(i,"");
        }
    }

    private final class NatFBuild implements Step<List<Key>> {
        final List<State> schemas;
        final Legal legal;
        final List<NatFTable> pending = new ArrayList<>();
        final Map<String,Map<String,String>> assignedColumns = new HashMap<>();
        // Per-tuple total and next ordinal. Both passes stay interruptible, including many distinct rows.
        final Map<Map<String,String>,int[]> counts = new HashMap<>();
        long slots;
        int k, block, row;
        boolean indexing, middle, closed;
        List<Key> result;

        NatFBuild(List<Key> singles, List<NatFGroup> groups, Legal legal, List<State> schemas) {
            this.schemas = List.copyOf(schemas);
            this.legal = Objects.requireNonNull(legal);
            require(schemas.size()<=4096 && (groups.isEmpty() || !schemas.isEmpty()),"绑定目标缺失或超过 4096 种");
            var blocks = new HashSet<String>();
            for (State state : schemas)
                require(!state.block().isBlank() && blocks.add(state.block()),"方块定义缺失或重复");
            var byId = new LinkedHashMap<String,Key>();
            var used = new HashMap<String,Set<String>>();
            for (Key single : singles) {
                require(single.columns().size()==1 && byId.put(single.id(),single)==null,"独立计划重复或列数错误");
                var name = single.columns().getFirst();
                var sources = owners.get(single.id());
                require(catalogNames==null || name.equals(catalogNames.get(single.id())),
                    "属性不属于当前目标或列名已变化 · "+name);
                var assigned = used.computeIfAbsent(name,x -> new HashSet<>());
                if (sources==null) require(assigned.add("*"),"同名属性需要注册表区分来源 · "+name);
                else for (var id : sources) require(assigned.add(id),"同一方块的属性不能由多个计划处理 · "+name);
            }
            var consumed = new HashSet<String>();
            var first = new HashMap<String,NatFTable>();
            var ids = new HashSet<>(byId.keySet());
            for (var group : groups) {
                require(ids.add(group.id()),"绑定编号与已有计划冲突");
                for (String ref : group.keys()) require(consumed.add(ref),"属性重复绑定 · "+ref);
                Key key = group.resolve(byId);
                first.put(group.keys().getFirst(),new NatFTable(key,group.keys(),false));
            }
            for (Key single : singles) {
                if (first.containsKey(single.id())) pending.add(first.get(single.id()));
                else if (!consumed.contains(single.id()))
                    pending.add(new NatFTable(single,List.of(single.id()),schemas.isEmpty() && catalogNames==null));
            }
        }

        private boolean owns(NatFTable table, State s) {
            if (!s.values().keySet().containsAll(table.key.columns())) return false;
            if (!owners.isEmpty()) for (String ref : table.refs)
                if (!owners.get(ref).contains(s.block())) return false;
            return true;
        }

        private void schema(NatFTable table, Slice slice) {
            State state = schemas.get(block);
            int size = table.key.rows().size();
            if (row==0) {
                slice.meter().charge(table.refs.size());
                if (!owns(table,state)) { block++; return; }
                slots += (long)size * table.refs.size();
                require(slots<=LIMIT,"状态映射超过 200 万，请减少目标、属性或组合行");
                table.masks.put(state.block(),new BitSet());
                var columns = assignedColumns.computeIfAbsent(state.block(),id -> new HashMap<>());
                for (var col : table.key.columns())
                    require(columns.putIfAbsent(col,table.key.id())==null,"同一列重复写入 · "+col);
                if (!table.group()) { block++; return; }
            }
            slice.meter().charge(table.refs.size());
            Row test=table.key.rows().get(row);
            if (legal.accepts(state,(registry==null?test:registry.output(state.block(),test)).values())) {
                table.masks.get(state.block()).set(row);
                table.supported.set(row);
            }
            if (++row==size) { row=0; block++; }
        }

        private void index(NatFTable table) {
            var key = table.key;
            if (key.rows().get(row).w()>0) table.enabled=true;
            var tuple = key.rows().get(row).values();
            if (middle) {
                int[] count = counts.get(tuple);
                if (count[1]++==(count[0]-1)/2) table.index.put(tuple,row);
            } else {
                switch (key.occurrence()) {
                    case FIRST -> table.index.putIfAbsent(tuple,row);
                    case LAST -> table.index.put(tuple,row);
                    case MIDDLE -> counts.computeIfAbsent(tuple,v -> new int[2])[0]++;
                }
            }
            if (++row<key.rows().size()) return;
            row=0;
            if (!middle && key.occurrence()==Occurrence.MIDDLE) {
                middle=true;
                return;
            }
            counts.clear();
            k++;
            block=0;
            middle=indexing=false;
        }

        @Override public boolean advance(Slice slice) {
            if (closed) throw new IllegalStateException("绑定校验已结束");
            while (k<pending.size()) {
                if (!slice.more()) return false;
                var table = pending.get(k);
                if (block<schemas.size()) { schema(table,slice); continue; }
                if (!indexing) {
                    if (table.group()) {
                        int gap = table.supported.nextClearBit(0);
                        require(gap>=table.key.rows().size(),"组合索引 "+gap+" 在所有目标中均非法，请检查绑定和模组版本");
                    }
                    indexing=true;
                }
                slice.meter().charge(table.refs.size());
                index(table);
            }
            slice.stop().check();
            if (result==null) {
                var ready = new LinkedHashMap<String,NatFTable>();
                for (var table : pending) ready.put(table.key.id(),table);
                result = pending.stream().map(t -> t.key).toList();
                tables = Collections.unmodifiableMap(ready);
                mappedSlots = slots;
                columnOwners = assignedColumns;
            }
            return true;
        }

        @Override public List<Key> result() {
            if (result==null) throw new IllegalStateException("绑定校验尚未完成");
            return result;
        }
        @Override public void close() { closed=true; pending.clear(); counts.clear(); }
    }

    @Override public Index encode(Key key, State state) {
        var table = tables.get(key.id());
        if (table==null || !table.matches(key)) return new Index(-1,"F_STALE");
        return table.read(state);
    }
    Index center(Key key,State state){
        var table=tables.get(key.id());
        if(table==null||!table.matches(key))return new Index(-1,"F_STALE");
        return table.center(state);
    }

    @Override public Optional<Row> decode(Key key, State target, int i, Legal legal) {
        if (target==null || i<0 || i>=key.rows().size()) return Optional.empty();
        var table = tables.get(key.id());
        if (table==null || !table.matches(key) || !table.allowed(target.block(),i)
            || !table.center(target).found()) return Optional.empty();
        Row row = key.rows().get(i);
        if(registry!=null)row=registry.output(target.block(),row);
        // For a single property, the 1.0.7 candidate set is its registered domain.
        // A cross-property constraint must reject the whole merged result, never
        // silently delete just one proposed column and apply the others.
        if (!table.group() && legal instanceof NatFRegistry registry)
            return registry.singleAllowed(target,key,row) ? Optional.of(row) : Optional.empty();
        return legal.accepts(target,row.values()) ? Optional.of(row) : Optional.empty();
    }

    /** Adapter for the existing linear kernel. Numeric tokens are private to the kernel and
     * must never be decoded as registered property names or stored in the catalog. */
    static Rule linearRule(Key group) {
        require(group.columns().size()>1 && !group.ring(),"请把非循环绑定组交给线性核");
        var rule = new Rule();
        rule.enabled=true;
        rule.height=group.height();
        rule.occurrence=group.occurrence();
        for (int i=0;i<group.rows().size();i++)
            rule.items.add(new Item(Integer.toString(i),group.rows().get(i).weight()));
        return rule;
    }

    /** Use for one center's A.scan. Source membership alone cannot establish cross-block legality. */
    Codec forTarget(State target, Legal legal) {
        return new Codec() {
            final Map<String,Map<Integer,Boolean>> checked = new HashMap<>();
            @Override public Index encode(Key key, State sample) {
                var index = NatFBindings.this.encode(key,sample);
                if (!index.found() || key.columns().size()==1) return index;
                boolean ok = checked.computeIfAbsent(key.id(),x -> new HashMap<>())
                    .computeIfAbsent(index.value(),i -> decode(key,target,i,legal).isPresent());
                return ok ? index : new Index(-1,"F_INCOMPATIBLE");
            }
            @Override public Optional<Row> decode(Key key, State state, int i, Legal validator) {
                return NatFBindings.this.decode(key,state,i,validator);
            }
        };
    }

    record NatFResult(State state, Map<String,String> skipped, String reason) {
        NatFResult { skipped=Map.copyOf(skipped); }
        boolean changed() { return reason.isEmpty(); }
    }

    /** Selected indices from B/E only. No sample, draw, mutation of the site or partial write here. */
    NatFResult merge(Site site, Map<String,Integer> picks, Legal legal) {
        var source = site.state();
        var skipped = new LinkedHashMap<String,String>();
        if (!site.writable()) return new NatFResult(source,skipped,site.valid() ? "F_EDGE" : site.reason());
        require(tables.keySet().containsAll(picks.keySet()),"所选组合不属于当前计划");
        var edits = new LinkedHashMap<String,String>();
        for (var table : tables.values()) {
            Key key = table.key;
            String id = key.id();
            Index current = table.read(source);
            if (!current.found()) { skipped.put(id,current.reason()); continue; }
            if (!picks.containsKey(id)) continue;
            var candidate = decode(key,source,picks.get(id),legal);
            if (candidate.isEmpty()) { skipped.put(id,"ILLEGAL"); continue; }
            if (candidate.get().w()==0) { skipped.put(id,"ZERO"); continue; }
            for (var e : candidate.get().values().entrySet())
                require(edits.putIfAbsent(e.getKey(),e.getValue())==null,"绑定与独立属性写入重叠");
        }
        return combine(source,edits,legal,skipped);
    }

    // Also used by the sliced host, which decodes just one key at a time.
    static NatFResult combine(State source, Map<String,String> edits, Legal legal, Map<String,String> skipped) {
        var values = new LinkedHashMap<>(source.values());
        values.putAll(edits);
        if (values.equals(source.values())) return new NatFResult(source,skipped,"SAME");
        if (!legal.accepts(source,Map.copyOf(edits))) return new NatFResult(source,skipped,"COMBINATION");
        return new NatFResult(new State(source.block(),values),skipped,"");
    }
}
