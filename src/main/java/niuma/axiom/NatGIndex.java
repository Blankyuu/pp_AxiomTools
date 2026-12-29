package niuma.axiom;

import java.util.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatGLayer.View;

/** A bounded, per-key view of the frozen host result. Only the client thread touches it. */
final class NatGIndex {
    static final int MAX_DETAILS = 100_000, MAX_MARKS = 2048, PAGE = 8192;
    final Job job;
    final Changes shown;
    final Key key;
    final List<P> rejected;
    // Visible points refresh their priority. When the input is larger than the cache, a
    // later visible point may replace an old off-screen entry, including after a camera turn.
    private final LinkedHashMap<P, Diagnostic> details = new LinkedHashMap<>(64, .75f, true);
    private final Set<P> retained = new LinkedHashSet<>();
    private int nextPoint, nextTarget;
    private View lastView;
    private boolean truncated;

    NatGIndex(Job job, Changes shown, Key key) {
        this(job, shown, key, List.of());
    }
    NatGIndex(Job job, Changes shown, Key key, List<P> rejected) {
        this.job = job;
        this.shown = shown;
        this.key = key;
        if(shown.counts().containsKey("ADDED")||shown.counts().containsKey("RESMOOTHED")){
            var extra=new LinkedHashSet<>(rejected);
            for(P p:shown.changed().keySet())if(!job.original().at(p).target())extra.add(p);
            this.rejected=List.copyOf(extra);
        }else this.rejected = rejected;
    }

    private void readPage(Surface surface) {
        var points = shown.points();
        if (truncated && nextPoint == points.size()) nextPoint = 0;
        int remaining = PAGE;
        while (nextPoint < points.size() && remaining-- > 0) {
            Diagnostic d = points.get(nextPoint++);
            if (!d.key().equals(key.id()) || (!job.original().cells().containsKey(d.pos())&&!shown.changed().containsKey(d.pos()))) continue;
            if (truncated && details.containsKey(d.pos())) continue;
            if (details.size() == MAX_DETAILS) {
                truncated = true;
                if (!surface.visible(d.pos())) continue;
                details.pollFirstEntry();
            }
            details.put(d.pos(), d);
        }
    }

    private NatGDetail detail(P p, Diagnostic d) {
        return new NatGDetail(key, p, job.original().at(p), shown, d);
    }

    private boolean mark(View view, Surface surface, P p) {
        if (!details.containsKey(p) && job.original().at(p).valid() && !shown.changed().containsKey(p)) return false;
        if (!surface.visible(p)) return false;
        Diagnostic d = details.get(p);
        var info = detail(p, d);
        if (!info.show(view)) return false;
        info.paint(view, surface);
        return true;
    }

    void draw(View view, P hovered, Surface surface) {
        if (lastView != view) {
            retained.clear();
            nextTarget = 0;
            lastView = view;
        }
        P hit = hovered != null && (job.original().cells().containsKey(hovered)||shown.changed().containsKey(hovered))
            && surface.visible(hovered) ? hovered : null;
        if (hit == null && view == View.MODEL) return;
        readPage(surface);
        NatGDetail focus = hit == null ? null : detail(hit, details.get(hit));
        if (focus != null) focus.describe(surface);
        if (truncated) surface.text("诊断缓存已截断至 100000 条，分帧优先显示可见点，汇总和实际修改完整");
        else if (nextPoint < shown.points().size())
            surface.text("正在读取已有诊断 " + nextPoint + " / " + shown.points().size());
        if (view == View.MODEL) return;

        // Hover is first even when the screen is full. Keep still-visible marks stable across pages.
        int limit = MAX_MARKS;
        if (focus != null) {
            retained.remove(hit);
            if (focus.show(view)) {
                focus.paint(view, surface);
                limit--;
            }
        }
        int kept = 0;
        for (Iterator<P> it = retained.iterator(); it.hasNext();) {
            P p = it.next();
            if (kept == limit || !mark(view, surface, p)) it.remove();
            else kept++;
        }
        List<P> targets = job.original().targets();
        int size = targets.size() + rejected.size();
        int probes = Math.min(PAGE, size);
        for (int i = 0; i < probes && retained.size() < limit; i++) {
            P p = nextTarget < targets.size() ? targets.get(nextTarget) : rejected.get(nextTarget - targets.size());
            if (++nextTarget == size) nextTarget = 0;
            if (!p.equals(hit) && !retained.contains(p) && mark(view, surface, p)) retained.add(p);
        }
        if (retained.size() == limit && size > limit)
            surface.text("已达可见标记上限 " + MAX_MARKS + "，仅截断显示");
        else if (size > PAGE)
            surface.text("大范围按视口分帧检查，每帧最多 " + PAGE + " 个新位置");
        if (retained.isEmpty() && (focus == null || !focus.show(view)))
            surface.text("当前视图暂无可显示的标记");
    }
}
