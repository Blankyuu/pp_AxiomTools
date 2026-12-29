package niuma.axiom;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import imgui.moulberry92.ImGui;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;

/** Local panel and client-frame driver. The tool owns the host, its snapshot and G's layer. */
final class NatDPanel implements LocalUi, SettingsPart {
    interface NatDHost {
        Stamp current();
        boolean allowed();
        default Selection selection() { return NatDSelection.current(); }
        NatDRequest begin(Selection selected, NatDArea cache);
        Read fresh(Selection selected);
        // Return true only once this exact preview has been displayed. No sampling here.
        boolean show(Changes changes);
        void clear();
    }

    record NatDRequest(Stamp stamp, Read view, Plan plan, Commit gate) {
        NatDRequest {
            Objects.requireNonNull(stamp);
            Objects.requireNonNull(view);
            Objects.requireNonNull(plan);
            Objects.requireNonNull(gate);
        }
    }

    static final Fragment BRUSH = Fragment.off(Slot.D);
    static final Fragment SELECTION = new Fragment(Slot.D, VERSION, Map.of("mode", "selection"));
    private final Thread owner = Thread.currentThread();
    private final NatDHost host;
    private final NatDArea area;
    private Fragment mode = BRUSH;
    private Selection selected;
    private NatDRequest request;
    private Step<List<P>> scanning;
    private Step<Changes> computing, verifying;
    private Changes shown;
    private boolean queued, displayed, confirming;
    private Stamp origin;
    private long count;
    private int valid;
    private String status = "";

    NatDPanel(NatDHost host) {
        this.host = Objects.requireNonNull(host);
        area = new NatDArea(host::current, host::allowed);
    }

    private void client() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("请在客户端操作选区面板");
    }

    public Fragment save() { client(); return mode; }

    public void validate(Fragment draft) {
        if (!BRUSH.equals(draft) && !SELECTION.equals(draft))
            throw new IllegalArgumentException("应用范围片段无效，请选择当前笔刷或当前选区");
    }

    public void load(Fragment checked) {
        client();
        validate(checked);
        reset();
        mode = checked;
    }

    boolean selectionMode() { return SELECTION.equals(mode); }
    boolean busy() { return queued || selected != null; }
    String status() { return status; }

    private void discard(String reason) {
        boolean clear = selected != null;
        queued = displayed = confirming = false;
        origin = null;
        count = 0;
        selected = null;
        request = null;
        scanning = null;
        computing = verifying = null;
        shown = null;
        valid = 0;
        status = reason;
        try { area.cancel(); }
        finally { if (clear) host.clear(); }
    }

    @Override public void reset() {
        client();
        discard("");
    }

    private boolean canPreview(long count) {
        return selectionMode() && count > 0 && count <= SmoothStroke.MAX_POINTS && host.allowed();
    }

    boolean requestPreview() {
        client();
        if (!selectionMode()) return false;
        discard("");
        long n = host.selection().size();
        if (!canPreview(n)) {
            status = n == 0 ? "选区为空" : n < 0 || n > SmoothStroke.MAX_POINTS ?
                "请将选区缩小到 25 万格以内" : "当前没有编辑权限";
            return false;
        }
        origin = host.current();
        if (origin == null) { status = "请先进入可编辑的世界"; return false; }
        queued = true;
        return true;
    }

    private boolean sameSelection() {
        try { return selected != null && selected.size() == count; }
        catch (CancellationException changed) { return false; }
    }

    boolean canApply() {
        client();
        return displayed && !confirming && shown != null && !shown.changed().isEmpty()
            && host.allowed() && shown.stamp().equals(host.current()) && sameSelection();
    }

    boolean requestApply() {
        client();
        if (!canApply()) return false;
        confirming = true;
        return true;
    }

    @Override public boolean input(Input e) {
        client();
        return switch (e.event()) {
            case CLEAR, DESELECT, WORLD_CHANGE -> { reset(); yield false; }
            case CANCEL -> {
                if (!busy()) yield false;
                discard("已取消，未提交");
                yield !e.editing(); // also let the modal handle its own Esc
            }
            case CONFIRM -> e.overWorld() && !e.editing() && shown != null &&
                shown.stamp().equals(e.stamp()) && requestApply();
            default -> false; // D never captures brush strokes or picks points from a viewport.
        };
    }

    private boolean sameTool() {
        Stamp now = host.current();
        return now != null && origin != null && origin.world() == now.world() && origin.tool() == now.tool()
            && origin.dimension().equals(now.dimension());
    }

    private void stale() {
        boolean sameTool = sameTool();
        discard("世界或工具已切换，已取消");
        if (sameTool && host.allowed() && requestPreview()) status = "旧预览已失效，正在重新计算";
    }

    /** Call once per active client world frame, with a fresh deadline and the same operation meter. */
    void tick(Slice slice) {
        client();
        if (!busy()) return;
        try {
            if (slice.stop().cancelled() || !host.allowed()) {
                discard("操作已取消或权限失效，未提交");
                return;
            }
            if (queued) {
                if (!sameTool()) { discard("世界或工具已切换，已取消"); return; }
                queued = false;
                selected = host.selection();
                count = selected.size();
                if (!canPreview(count)) { discard("选区无效，请重新选择"); return; }
                request = host.begin(selected, area);
                scanning = area.targets(request.stamp(), selected, request.view());
            }
            if (!sameTool() || !request.stamp().equals(host.current()) || !sameSelection()) { stale(); return; }
            if (scanning != null) {
                if (!scanning.advance(slice)) return;
                List<P> targets = scanning.result();
                scanning.close();
                scanning = null;
                valid = targets.size();
                computing = area.preview(request.stamp(), targets, request.plan(), p -> {});
            }
            if (computing != null) {
                if (!computing.advance(slice)) return;
                shown = computing.result();
                computing.close();
                computing = null;
                status = shown.changed().isEmpty() ? "没有可应用的变化" : "请核对预览后应用";
            }
            // Draw every world frame. A slow renderer cannot consume the verification deadline.
            boolean visible = host.show(shown);
            if (request == null) return;
            displayed = visible;
            if (!confirming) return;
            if (!visible) { discard("预览不可见，已取消应用"); return; }
            if (verifying == null) verifying = area.verify(shown, host.fresh(selected));
            Slice review = new Slice(System.nanoTime() + 3_000_000L, slice.stop(), slice.meter());
            if (!verifying.advance(review)) return;
            Changes checked = verifying.result();
            verifying.close();
            verifying = null;
            Result result = area.apply(checked, slice.stop(), request.gate());
            if (result == Result.STALE) { stale(); return; }
            discard(switch (result) {
                case SENT -> "已交给宿主提交 " + checked.changed().size() + " 格";
                case DENIED -> "编辑权限失效，未提交";
                case EMPTY -> "没有可应用的变化";
                case ALREADY_SENT -> "已处理，未重复提交";
                case CANCELLED -> "已取消，未提交";
                default -> "变更未通过检查，请重新预览";
            });
        } catch (CancellationException cancelled) {
            if (request != null && !slice.stop().cancelled() && host.allowed() &&
                (verifying != null || !request.stamp().equals(host.current()) || !sameSelection())) stale();
            else discard("操作已取消或选区变化，请重新预览");
        } catch (RuntimeException | Error failure) {
            discard("选区操作中断，请核实结果，未自动重发");
            throw failure;
        }
    }

    interface NatDWidgets {
        void text(String text);
        boolean choice(String label, boolean active);
        boolean button(String label, boolean enabled);
    }

    private static final NatDWidgets IMGUI = new NatDWidgets() {
        public void text(String text) { ImGui.textWrapped(text); }
        public boolean choice(String label, boolean active) { return NatOptionsUi.choice(label, active); }
        public boolean button(String label, boolean enabled) {
            ImGui.beginDisabled(!enabled);
            try { return (NatOptionsUi.across(15)?ImGui.button(label+"###"+label):NatOptionsUi.action(label)) && enabled; }
            finally { ImGui.endDisabled(); }
        }
    };

    @Override public void render(Fragment value, Consumer<Fragment> propose, Consumer<String> warn) {
        client();
        ImGui.pushID("niuma_state_smooth_D");
        try { controls(value, propose, IMGUI); }
        catch (RuntimeException failure) {
            discard("面板操作中断，请重新预览");
            warn.accept(status);
        } finally { ImGui.popID(); }
    }

    void controls(Fragment value, Consumer<Fragment> propose, NatDWidgets ui) {
        client();
        validate(value);
        if(ui==IMGUI)NatOptionsUi.header("笔刷","笔刷");
        if (ui.choice("当前笔刷", BRUSH.equals(value)) && !BRUSH.equals(value)) {
            propose.accept(BRUSH);
            return;
        }
        if(ui==IMGUI)NatOptionsUi.next(13);
        if (ui.choice("当前选区", SELECTION.equals(value)) && !SELECTION.equals(value)) {
            propose.accept(SELECTION);
            return;
        }
        if (!selectionMode() || !mode.equals(value)) return;

        long n = host.selection().size();
        ui.text("选区 " + n + " 格");
        if (n == 0) ui.text("请先在公理中选择区域");
        else if (n < 0 || n > SmoothStroke.MAX_POINTS) ui.text("选区过大，请缩小范围");
        else if (!host.allowed()) ui.text("当前没有编辑权限");
        if (ui.button("预览选区结果", canPreview(n))) { requestPreview(); return; }
        if(ui==IMGUI)NatOptionsUi.next(15);
        if (ui.button("应用", canApply() && canPreview(n))) requestApply();
        if(ui==IMGUI)NatOptionsUi.next(15);
        if (ui.button("取消", busy())) { discard("已取消，未提交"); return; }

        if (request != null && request.stamp().equals(host.current()) && host.allowed() && sameSelection()) {
            var p = area.progress();
            if (area.heavy()) ui.text("工作量已超过 2000 万次，可取消并缩小选区");
            if (shown == null || confirming)
                ui.text(p.stage() + " " + p.finished() + " / " + p.total());
            if (shown != null) {
                ui.text("有效目标 " + valid + " 格");
                ui.text("预计修改 " + shown.changed().size() + " 格");
                ui.text("其余 " + (n - shown.changed().size()) + " 格");
                reasons(ui, area.skipped(), "范围筛选");
                reasons(ui, shown.counts(), "计算统计");
            }
        }
        if (!status.isEmpty()) ui.text(status);
    }

    private static void reasons(NatDWidgets ui, Map<String,Long> counts, String stage) {
        for (var reason : SmoothStroke.Reason.values()) {
            long count = counts.getOrDefault(reason.name(), 0L);
            if (count > 0) ui.text(stage + " · " + reason.label + " " + count);
        }
        counts.forEach((code,n)->{
            if(code.startsWith("key_")||code.equals("truncated"))ui.text(stage+" · "+NatGDetail.explain(code)+" "+n);
        });
        long readOnly = counts.getOrDefault("D_READ_ONLY", 0L);
        if (readOnly > 0) ui.text(stage + " · 只读 " + readOnly);
    }
}
