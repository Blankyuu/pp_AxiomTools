package niuma.axiom;

import java.util.*;
import java.util.function.Consumer;
import imgui.moulberry92.type.ImString;
import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.SmoothSettings.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.NatFSettings.*;

/** Inline editor for SmoothPanel.properties. No global window, hotkey, world input or saved draft. */
final class NatFPanel implements LocalUi {
    private static final String PAYLOAD = "NAT_F_ROW_V1";
    private static final int PAGE = 12;
    private final NatFSettings settings;
    private NatFDraft draft;
    private String error = "";
    private int page;

    NatFPanel(NatFSettings settings) { this.settings = Objects.requireNonNull(settings); }

    static final class NatFLine {
        final List<String> cells;
        final ImString weight;
        final int number;

        NatFLine(List<String> values,String raw,int number) {
            cells = new ArrayList<>(values);
            weight = new ImString(raw,48);
            this.number = number;
        }

        NatFRow row(int index) {
            String raw = weight.get().trim();
            try {
                Double value = raw.isEmpty() ? null : Double.valueOf(raw);
                require(value==null || value>=0 && value<=1e12,"索引 "+index+" 的权重必须在 0 到 10¹² 之间");
                return new NatFRow(cells,value);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("索引 "+index+" 的权重请填非负数，留空按 1");
            }
        }
    }

    static final class NatFDraft {
        final NatFSettings origin;
        final long revision;
        final int editing;
        final String id;
        final List<String> keys = new ArrayList<>();
        final List<NatFLine> lines = new ArrayList<>();
        Occurrence occurrence = Occurrence.FIRST;
        boolean unbind;
        private int next;

        NatFDraft(NatFSettings origin,int editing) {
            this.origin = origin;
            this.editing = editing;
            revision = origin.revision();
            if (editing<0) {
                id = "F:"+UUID.randomUUID();
            } else {
                var g = origin.groups().get(editing);
                id = g.id();
                keys.addAll(g.keys());
                occurrence = g.occurrence();
                for (var row : g.rows()) lines.add(new NatFLine(row.values(),Objects.toString(row.weight(),""),next++));
            }
        }

        void toggle(String ref) {
            require(editing<0 && lines.isEmpty(),"已有组合行，请先解除或取消后重建");
            if (keys.remove(ref)) return;
            var spec = origin.registry.selected.get(ref);
            require(spec!=null && !origin.bound(ref),"该属性未选中或已绑定");
            require(keys.size()<MAX_COLUMNS,"最多选择 32 个属性");
            for (var key : keys) require(!origin.registry.selected.get(key).name.equals(spec.name),"同名属性不能绑定在同一组");
            keys.add(ref);
        }

        // Start only from a real source default. No enumeration of possible combinations.
        void addDefault() {
            require(keys.size()>=2,"请至少选择两个属性");
            require(lines.size()<MAX_ROWS,"组合行数已达上限");
            var specs = keys.stream().map(origin.registry.selected::get).toList();
            for (State s : origin.registry.schemas) {
                if (specs.stream().allMatch(p -> p.owners.containsKey(s.block()))) {
                    var values = specs.stream().map(p -> s.values().get(p.name)).toList();
                    lines.add(new NatFLine(values,"",next++));
                    return;
                }
            }
            throw new IllegalArgumentException("没有同时拥有这些属性的目标方块");
        }

        void duplicate(int index) {
            require(lines.size()<MAX_ROWS,"组合行数已达上限");
            var from = lines.get(index);
            lines.add(index+1,new NatFLine(from.cells,from.weight.get(),next++));
        }

        void move(int from,int to) {
            if (from>=0 && from<lines.size() && to>=0 && to<lines.size() && from!=to)
                lines.add(to,lines.remove(from));
        }

        void remove(int index) { lines.remove(index); }

        Fragment proposed() {
            require(origin.revision()==revision,"绑定草稿已过期，请重新打开");
            var all = new ArrayList<>(origin.groups());
            if (unbind && editing>=0) all.remove(editing);
            else {
                require(!lines.isEmpty(),"请至少添加一行组合");
                var rows = new ArrayList<NatFRow>();
                for (int i=0;i<lines.size();i++) rows.add(lines.get(i).row(i));
                var group = new NatFGroup(id,keys,occurrence,rows);
                if (editing<0) all.add(group); else all.set(editing,group);
            }
            return pack(all);
        }
    }

    boolean editing() { return draft!=null; }

    NatFDraft begin(int index) {
        require(index>=-1 && index<settings.groups().size(),"绑定组已更改，请重新打开");
        reset();
        return draft = new NatFDraft(settings,index);
    }

    void confirm(NatFDraft editor,Fragment value,Consumer<Fragment> propose) {
        require(editor!=null && draft==editor && settings.revision()==editor.revision
            && settings.save().equals(value),"绑定草稿已过期，请重新打开");
        Fragment candidate = editor.proposed();
        settings.validate(candidate);
        propose.accept(candidate);  // The host validates all slots, then loads atomically or throws.
        reset();
    }

    @Override public void reset() { draft=null; error=""; page=0; }

    @Override public boolean input(Input event) {
        return switch (event.event()) {
            case CANCEL -> { boolean had = editing(); reset(); yield had; }
            case CLEAR, DESELECT, WORLD_CHANGE -> { reset(); yield false; }
            default -> false;
        };
    }

    private void overview() {
        textWrapped("绑定属性组 · "+settings.groups().size()+" 组");
        for (int i=0;i<settings.groups().size();i++) {
            var group = settings.groups().get(i);
            var names = group.keys().stream().map(k -> settings.registry.selected.get(k).name).toList();
            pushID(group.id());
            try {
                textWrapped(String.join(" · ",names)+"  共 "+group.rows().size()+" 行");
                if (NatOptionsUi.action("编辑或解除")) begin(i);
            } finally { popID(); }
        }
        if (NatOptionsUi.action("＋ 绑定属性组")) begin(-1);
    }

    private void selectColumns(NatFDraft d) {
        textWrapped("先在属性列表勾选目标键。这里按点击顺序排列各列，已绑定的键不能重复选择。");
        for (var spec : settings.registry.selected.values()) {
            if (settings.bound(spec.key)) continue;
            pushID(spec.key);
            try {
                int position = d.keys.indexOf(spec.key);
                boolean change = checkbox("##bind",position>=0);
                sameLine();
                textWrapped((position<0 ? "" : (position+1)+" · ")+spec.name+" · "+spec.type());
                if (isItemHovered()) setTooltip(String.join("\n",spec.owners.keySet()));
                if (change) d.toggle(spec.key);
            } finally { popID(); }
        }
        if (NatOptionsUi.action("用默认状态建首行")) d.addDefault();
    }

    private static void field(NatFLine line, int col, Spec spec) {
        pushID(col);
        try {
            textWrapped(spec.name);
            setNextItemWidth(-1);
            if (beginCombo("##cell",line.cells.get(col))) {
                try {
                    for (String token : spec.allowed) if (selectable(token)) line.cells.set(col,token);
                } finally { endCombo(); }
            }
        } finally { popID(); }
    }

    private void rows(NatFDraft d) {
        textWrapped("每行作为一个索引。拖动「=」调序。权重留空按 1，0 可读取但不会被选作输出。");
        String[] labels = {"首次","中间（偶数取前）","末次"};
        textWrapped("重复行读回位置");
        setNextItemWidth(-1);
        if (beginCombo("##occurrence",labels[d.occurrence.ordinal()])) {
            for (var o : Occurrence.values()) if (selectable(labels[o.ordinal()])) d.occurrence=o;
            endCombo();
        }

        int lastPage = Math.max(0,(d.lines.size()-1)/PAGE);
        page = Math.clamp(page,0,lastPage);
        if (lastPage>0) {
            textWrapped("第 "+(page+1)+" / "+(lastPage+1)+" 页");
            if (smallButton("上一页") && page>0) page--;
            if (getContentRegionAvailX()>5*getFontSize()) sameLine();
            if (smallButton("下一页") && page<lastPage) page++;
        }
        int from=-1, to=-1, copy=-1, remove=-1;
        boolean visible = beginChild("##sequence",-1,12*getFrameHeightWithSpacing(),true);
        try {
            if (visible) for (int i=page*PAGE;i<Math.min((page+1)*PAGE,d.lines.size());i++) {
                var line = d.lines.get(i);
                pushID(line.number);
                try {
                    button("=",getFrameHeight(),getFrameHeight());
                    if (beginDragDropSource()) {
                        setDragDropPayload(PAYLOAD,line);
                        textUnformatted("移动索引 "+i);
                        endDragDropSource();
                    }
                    if (beginDragDropTarget()) {
                        Object payload = acceptDragDropPayload(PAYLOAD);
                        if (payload instanceof NatFLine src) { from=d.lines.indexOf(src); to=i; }
                        endDragDropTarget();
                    }
                    sameLine();
                    textWrapped("索引 "+i);
                    for (int j=0;j<d.keys.size();j++) field(line,j,settings.registry.selected.get(d.keys.get(j)));
                    textUnformatted("相对权重");
                    setNextItemWidth(-1);
                    inputText("##weight",line.weight);
                    float ems = getContentRegionAvailX()/getFontSize();
                    if (smallButton("复制")) copy=i;
                    if (ems>=9) sameLine();
                    if (smallButton("删除")) remove=i;
                    if (ems>=18) sameLine();
                    if (smallButton("上移")) { from=i; to=i-1; }
                    if (ems>=9) sameLine();
                    if (smallButton("下移")) { from=i; to=i+1; }
                    separator();
                } finally { popID(); }
            }
        } finally { endChild(); }
        if (remove>=0) d.remove(remove);
        else if (copy>=0) { d.duplicate(copy); page=(copy+1)/PAGE; }
        else if (from>=0 && to>=0 && to<d.lines.size()) { d.move(from,to); page=to/PAGE; }
        if (NatOptionsUi.action("＋ 默认组合行")) { d.addDefault(); page=(d.lines.size()-1)/PAGE; }
    }

    @Override public void render(Fragment value,Consumer<Fragment> propose,Consumer<String> warn) {
        pushID("niuma_NatFBindings_v1");
        try {
            if (!settings.save().equals(value) || editing() && settings.revision()!=draft.revision) {
                reset();
                warn.accept("绑定设置已更改，请重新打开编辑器");
                return;
            }
            if (!editing()) { overview(); return; }
            var d = draft;
            if (isKeyPressed(imgui.moulberry92.flag.ImGuiKey.Escape)) {
                reset();
                return;
            }
            if (d.editing>=0 && NatOptionsUi.option("解除本组",d.unbind)) d.unbind=!d.unbind;
            if (d.unbind) textWrapped("确认后恢复各属性原有的独立规则。");
            else if (d.editing<0 && d.lines.isEmpty()) selectColumns(d);
            else rows(d);
            if (!error.isEmpty()) textWrapped(error);
            int action=NatOptionsUi.actions(d.unbind?"确认解除":"保存绑定","取消");
            if(action==0)confirm(d,value,propose);
            if(action==1)reset();
        } catch (IllegalArgumentException ex) {
            error = Objects.toString(ex.getMessage(),"绑定编辑未完成");
            warn.accept(error);
        } finally { popID(); }
    }
}
