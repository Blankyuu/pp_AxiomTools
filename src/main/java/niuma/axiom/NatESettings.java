package niuma.axiom;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.*;

/** One candidate schema per editing session, after F grouping and B directions. */
final class NatESettings implements SettingsPart {
    private final Params base;
    private final Map<String, Key> keys = new LinkedHashMap<>();
    private Fragment active = Fragment.off(Slot.E);

    NatESettings(Params base, List<Key> available) {
        this.base = Objects.requireNonNull(base);
        for (Key k : available) {
            require(!k.id().isBlank() && keys.putIfAbsent(k.id(), k) == null, "循环设置中的键为空或重复");
        }
    }

    private static String conflict(Key k, Params p) {
        if (k.bool()) return "布尔键按阈值切换，不能使用循环列表。";
        if (k.direction() != Direction.BOTH)
            return "循环列表首尾相邻，无法区分仅增加和仅减少。请先改为双向。";
        if (p.convertHeight() && p.offset() == Offset.Y && k.height() != 0)
            return "高度换算需要线性索引。请先将此键的每格偏移设为 0，或关闭高度换算。";
        return "";
    }

    static void checkRing(Key k, Params p) {
        String reason = conflict(k, p);
        if (!reason.isEmpty()) throw new IllegalArgumentException(String.join("、", k.columns()) + " · " + reason);
    }

    private Key lookup(String id) {
        var k = keys.get(id);
        require(k != null, "循环列表引用的属性或绑定组不存在，请检查目标与绑定。");
        return k;
    }

    private Set<String> read(Fragment f) {
        require(f != null && f.slot() == Slot.E && f.version() == VERSION, "循环设置归属或版本错误");
        if (f.fields().isEmpty()) return Set.of();
        require(f.fields().keySet().equals(Set.of("rings")), "循环设置含未知字段");
        String json = f.fields().get("rings");
        require(json.length() <= SmoothPresets.MAX && json.getBytes(UTF_8).length <= SmoothPresets.MAX,
                "循环设置超过 4 MiB");
        var ids = new TreeSet<String>();
        try (var input = new JsonReader(new StringReader(json))) {
            input.beginArray();
            while (input.hasNext()) {
                require(input.peek() == JsonToken.STRING, "循环列表必须使用字符串键");
                String id = input.nextString();
                require(ids.add(id), "循环列表包含重复键");
                checkRing(lookup(id), base);
            }
            input.endArray();
            require(input.peek() == JsonToken.END_DOCUMENT, "循环设置含多余内容");
        } catch (IOException | IllegalStateException e) {
            throw new IllegalArgumentException("循环设置不是有效的字符串数组", e);
        }
        return ids;
    }

    private static Fragment encode(Set<String> sorted) {
        if (sorted.isEmpty()) return Fragment.off(Slot.E);
        String json = SmoothPresets.JSON.toJson(sorted);
        require(json.getBytes(UTF_8).length <= SmoothPresets.MAX, "循环设置超过 4 MiB");
        return new Fragment(Slot.E, VERSION, Map.of("rings", json));
    }

    @Override public Fragment save() { return active; }
    @Override public void validate(Fragment draft) { read(draft); }
    @Override public void load(Fragment checked) { active = encode(read(checked)); }

    /** Resolve only from the checked fragment. A missing fragment clears stale ring flags. */
    List<Key> plan() {
        var ids = read(active);
        var result = new ArrayList<Key>();
        for (var k : keys.values()) {
            boolean ring = ids.contains(k.id());
            result.add(k.ring() == ring ? k : new Key(k.id(), k.columns(), k.rows(), k.bool(),
                    k.threshold(), k.height(), k.occurrence(), ring, k.direction()));
        }
        return List.copyOf(result);
    }

}
