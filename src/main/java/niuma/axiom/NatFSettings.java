package niuma.axiom;

import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.*;

/** Slot F v1. The outer NSS2 reader must reject duplicate fields before creating a Map. */
final class NatFSettings implements SettingsPart {
    static final int MAX_GROUPS = 64, MAX_COLUMNS = 32, MAX_ROWS = 65536;
    static final Fragment OFF = Fragment.off(Slot.F);
    final NatFRegistry registry;
    private Fragment active = OFF;
    private List<NatFGroup> current = List.of();
    private long revision;

    record NatFRow(List<String> values, Double weight) {
        NatFRow {
            values = List.copyOf(values);
            require(values.size()>=2 && values.size()<=MAX_COLUMNS &&
                values.stream().noneMatch(String::isBlank),"组合行缺值或过宽");
            require(weight==null || weight>=0 && weight<=1e12,"组合权重必须在 0 到 10¹² 之间");
        }
    }

    // keys are Spec.key, not display names. Position in values is defined only by keys.
    record NatFGroup(String id, List<String> keys, Occurrence occurrence, List<NatFRow> rows) {
        NatFGroup {
            require(id!=null && id.matches("F:[a-zA-Z0-9_-]{1,64}"),"绑定组编号无效");
            keys = List.copyOf(keys);
            rows = List.copyOf(rows);
            require(keys.size()>=2 && keys.size()<=MAX_COLUMNS && new HashSet<>(keys).size()==keys.size()
                && keys.stream().noneMatch(String::isBlank),"请选择 2 至 32 个不同属性");
            require(occurrence!=null && !rows.isEmpty() && rows.size()<=MAX_ROWS,"重复映射无效或组合行数超限");
            for (var row : rows) require(row.values.size()==keys.size(),"每行必须完整填写所有属性");
        }

        Key resolve(Map<String,Key> singles) {
            var names = new ArrayList<String>();
            for (String ref : keys) {
                Key key = singles.get(ref);
                require(key!=null,"缺少已勾选的属性，请检查目标、跨类型设置和模组版本 · "+ref);
                String name = key.columns().getFirst();
                require(!names.contains(name),"同一组不能包含两个同名属性 · "+name);
                names.add(name);
            }
            var result = new ArrayList<Row>(rows.size());
            for (var row : rows) {
                var values = new LinkedHashMap<String,String>();
                for (int i=0;i<names.size();i++) values.put(names.get(i),row.values.get(i));
                result.add(new Row(values,row.weight));
            }
            return new Key(id,names,result,false,.5,0,occurrence,false,Direction.BOTH);
        }
    }

    NatFSettings(NatFRegistry registry) { this.registry = Objects.requireNonNull(registry); }

    private static void check(List<NatFGroup> list) {
        require(list.size()<=MAX_GROUPS,"最多 64 个绑定组");
        var ids = new HashSet<String>();
        var refs = new HashSet<String>();
        long cells = 0;
        for (var group : list) {
            require(ids.add(group.id),"绑定组编号重复");
            for (String ref : group.keys) require(refs.add(ref),"同一属性不能重复绑定 · "+ref);
            cells += (long)group.keys.size()*group.rows.size();
            require(cells<=2_000_000L,"组合属性映射过多");
        }
    }

    static Fragment pack(List<NatFGroup> groups) {
        if (groups.isEmpty()) return OFF;
        check(groups);
        String json = SmoothPresets.JSON.toJson(groups.toArray(NatFGroup[]::new));
        require(json.getBytes(UTF_8).length<=SmoothPresets.MAX,"绑定设置超过 4 MiB");
        return new Fragment(Slot.F,VERSION,Map.of("groups",json));
    }

    static List<NatFGroup> parse(Fragment fragment) {
        require(fragment!=null && fragment.slot()==Slot.F && fragment.version()==VERSION,"绑定片段归属或版本错误");
        if (fragment.fields().isEmpty()) return List.of();
        require(fragment.fields().keySet().equals(Set.of("groups")),"绑定设置含未知字段");
        String json = fragment.fields().get("groups");
        require(json.length()<=SmoothPresets.MAX && json.getBytes(UTF_8).length<=SmoothPresets.MAX,
            "绑定设置超过 4 MiB");
        try {
            var groups = List.of(SmoothPresets.JSON.fromJson(json,NatFGroup[].class));
            // Strict P1 encoding, including explicit nulls, types, field order and duplicates.
            require(pack(groups).equals(fragment),"绑定格式不符，存在缺失、重复、未知字段或非规范值");
            return groups;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (RuntimeException | StackOverflowError ex) {
            throw new IllegalArgumentException("绑定设置损坏，请检查键、行、重复映射与权重",ex);
        }
    }

    List<NatFGroup> groups() { return current; }
    long revision() { return revision; }
    boolean bound(String key) { return current.stream().anyMatch(g -> g.keys.contains(key)); }
    @Override public Fragment save() { return active; }

    private List<NatFGroup> checked(Fragment candidate) {
        var groups = parse(candidate);
        if (!groups.isEmpty()) {
            registry.checkLive();
            new NatFBindings(registry).compile(registry.singles,groups,registry,registry.schemas);
        }
        return groups;
    }

    @Override public void validate(Fragment draft) { checked(draft); }

    @Override public void load(Fragment candidate) {
        var next = checked(candidate);
        active = candidate;
        current = next;
        revision++;
    }
}
