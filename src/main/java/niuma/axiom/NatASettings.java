package niuma.axiom;

import java.util.*;
import java.util.function.Consumer;
import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;

/** Per-tool settings and local draft. Workers only consume Job.options. */
final class NatASettings implements SettingsPart, LocalUi {
    private static final List<String> AXES = List.of("XYZ","XY","XZ","YZ","X","Y","Z","CUSTOM");
    private static final List<String> MODES = List.of("NONE","SAME","COMPATIBLE");
    private static final List<String> NEIGHBORS = List.of("6","18","26");
    private static final Set<String> KEYS = Set.of("axes","x","y","z","connect","adjacency","path","exposed","top","surface");

    private Fragment active = Fragment.off(Slot.A);
    private Fragment source;
    private Map<String,String> draft;

    record NatAConfig(int x, int y, int z, String connect, int adjacency,
                      boolean path, boolean surface) {
        boolean linked() { return !connect.equals("NONE"); }
        int volume() { return (2*x+1)*(2*y+1)*(2*z+1); }
        // One scan per center and key. Includes the center even when it has no vote.
        long maxWork() {
            return (long)volume() * (1
                    + (linked() ? adjacency + 1 : 0));
        }
    }

    private static boolean flag(Map<String,String> f, String key) {
        String value = f.getOrDefault(key,"false");
        require(value.equals("true") || value.equals("false"),"邻域开关无效 · "+key);
        return value.equals("true");
    }

    private static int radius(Map<String,String> f, String axis, String axes, int base) {
        if (!axes.equals("CUSTOM")) {
            require(!f.containsKey(axis),"仅自定义方向可填写各轴半径");
            return axes.contains(axis.toUpperCase(Locale.ROOT)) ? base : 0;
        }
        String v = f.getOrDefault(axis,"");
        require(v.length()==1 && v.charAt(0)>='0' && v.charAt(0)<='8',"请填写三个 0 至 8 的整数半径");
        return v.charAt(0)-'0';
    }

    static NatAConfig parse(Fragment value, int base) {
        require(value.slot()==Slot.A && value.version()==1,"邻域片段归属或版本错误");
        require(base>=1 && base<=8,"基础邻域半径应为 1 至 8");
        var f = value.fields();
        require(f.size()<=KEYS.size() && KEYS.containsAll(f.keySet()),"邻域片段含未知字段");
        String axes = f.getOrDefault("axes","XYZ");
        String mode = f.getOrDefault("connect","NONE");
        String count = f.getOrDefault("adjacency","6");
        require(AXES.contains(axes) && MODES.contains(mode) && NEIGHBORS.contains(count),"方向、连通方式或相邻数无效");
        boolean path = flag(f,"path");
        require(!mode.equals("NONE") || (!path && count.equals("6")),"请先开启连通，再选择相邻方式或路径权重");
        flag(f,"exposed");flag(f,"top"); // Retired fields are validated but ignored.
        return new NatAConfig(radius(f,"x",axes,base),radius(f,"y",axes,base),radius(f,"z",axes,base),
                mode,Integer.parseInt(count),path,flag(f,"surface"));
    }

    public Fragment save() { return active; }
    public void validate(Fragment value) { parse(value,1); }
    public void load(Fragment value) {
        validate(value);
        active = value;
        reset();
    }
    public void reset() { source=null; draft=null; }
    boolean editing() { return draft!=null&&!draft.equals(source.fields()); }
    public boolean input(Input event) {
        switch (event.event()) {
            case CANCEL, CLEAR, DESELECT, WORLD_CHANGE -> reset();
            default -> {}
        }
        return false; // Never consume the host's cancel or viewport input.
    }

    private String choose(String key, String title, List<String> codes, String... labels) {
        String current = draft.getOrDefault(key,codes.getFirst());
        textWrapped(title);
        setNextItemWidth(-1);
        if (beginCombo("##"+key,labels[codes.indexOf(current)])) {
            try {
                for (int i=0;i<labels.length;i++) if (selectable(labels[i])) {
                    current=codes.get(i);
                    if (i==0) draft.remove(key); else draft.put(key,current);
                }
            } finally { endCombo(); }
        }
        return current;
    }

    public void render(Fragment value, Consumer<Fragment> propose, Consumer<String> warn) {
        if (!value.equals(source)) {
            try { validate(value); }
            catch (IllegalArgumentException e) { warn.accept(e.getMessage()); return; }
            source=value;
            draft=new HashMap<>(value.fields());
        }
        pushID("niuma_parallel_A");
        try {

            String axes = choose("axes","邻域方向",AXES,"全部 XYZ","平面 XY","平面 XZ","平面 YZ","仅 X","仅 Y","仅 Z","自定义");
            for (String key : List.of("x","y","z")) {
                if (axes.equals("CUSTOM")) {
                    int[] r={Integer.parseInt(draft.getOrDefault(key,"1"))};
                    textUnformatted(key.toUpperCase(Locale.ROOT)+" 半径");
                    setNextItemWidth(-1);
                    sliderInt("##"+key,r,0,8);
                    draft.put(key,Integer.toString(Math.clamp(r[0],0,8)));
                } else draft.remove(key);
            }
            int selected=NatOptionsUi.actions("关闭拓展","应用","取消修改");
            if(selected==0)draft.keySet().retainAll(Set.of("surface"));
            if (selected==1) {
                var next = new Fragment(Slot.A,VERSION,draft);
                try { validate(next); propose.accept(next); }
                catch (IllegalArgumentException e) { warn.accept(e.getMessage()); }
            } else if (selected==2) reset();
        } finally { popID(); }
    }
}
