package niuma.axiom;

import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import it.unimi.dsi.fastutil.longs.LongIterator;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import net.minecraft.class_2338;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;

/** Borrow the native selection for one operation. Never modify, copy or close Axiom's buffer. */
final class NatDSelection implements Selection {
    private final Supplier<SelectionBuffer> source;
    private final SelectionBuffer buffer;
    private final Thread owner = Thread.currentThread();

    static NatDSelection current() {
        return new NatDSelection(com.moulberry.axiom.clipboard.Selection::getSelectionBuffer);
    }

    NatDSelection(Supplier<SelectionBuffer> source) {
        this.source = source;
        buffer = Objects.requireNonNull(source.get(), "无法读取原生选区");
    }

    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("只能在客户端读取选区");
        if (source.get() != buffer) throw new CancellationException("原生选区已更换");
    }

    public long size() {
        check();
        // Empty.contains() is deliberately true in Axiom (unrestricted brush).
        return buffer.isEmpty() ? 0 : buffer.size();
    }

    public boolean contains(P p) {
        return size() > 0 && buffer.contains(p.x(), p.y(), p.z());
    }

    public Iterator<P> positions() {
        long count = size();
        if (count == 0) return Collections.emptyIterator();
        if (count < 0 || count > SmoothStroke.MAX_POINTS)
            throw new IllegalArgumentException("选区过大，请缩小范围");
        if (buffer instanceof SelectionBuffer.AABB)
            return box(point(buffer.min()), point(buffer.max()), count);
        if (buffer instanceof SelectionBuffer.Set set) {
            // Public 6.2.1 borrowed view. Only read the section keys and row bits.
            return new NatDRows(borrow(set));
        }
        throw new IllegalArgumentException("无法安全遍历此选区，请重新选择");
    }

    // BooleanRegion is in Axiom's nested client API, absent from P1's flat javac path.
    // Link the public 6.2.1 method once per enumeration, never in the per-block loop.
    private static PositionSet borrow(SelectionBuffer.Set set) {
        try {
            var getter = MethodHandles.publicLookup().findVirtual(ChunkedBooleanRegion.class,
                "unsafeGetPositionSet", MethodType.methodType(PositionSet.class));
            return (PositionSet)getter.invokeExact(set.selectionRegion);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("无法读取原生选区区段，请核对公理版本", failure);
        }
    }

    private static P point(class_2338 p) {
        return new P(p.method_10263(), p.method_10264(), p.method_10260());
    }

    static Iterator<P> box(P low, P high, long count) {
        long dx = (long) high.x() - low.x() + 1, dy = (long) high.y() - low.y() + 1;
        long dz = (long) high.z() - low.z() + 1;
        if (dx <= 0 || dy <= 0 || dz <= 0 || count <= 0 || count > SmoothStroke.MAX_POINTS ||
            dx > count || dy > count || dz > count || dx * dy * dz != count)
            throw new IllegalArgumentException("长方体选区范围与数量不符");
        return new Iterator<>() {
            long i;
            public boolean hasNext() { return i < count; }
            public P next() {
                if (!hasNext()) throw new NoSuchElementException();
                long n = i++;
                return new P(low.x() + (int)(n % dx), low.y() + (int)(n / dx % dy),
                             low.z() + (int)(n / dx / dy));
            }
        };
    }

    /** Axiom 6.2.1 PositionSet: a section has 256 (z,y) rows, low-to-high X bits.
     * D calls prepare(slice) before hasNext so even skipping empty rows can yield. */
    static final class NatDRows implements Iterator<P> {
        private final PositionSet points;
        private final LongIterator sections;
        private short[] data;
        private int x, y, z, row = 256, bits;
        private boolean end;

        NatDRows(PositionSet points) {
            this.points = points;
            sections = points.chunkKeySet().iterator();
        }

        boolean prepare(Slice slice) {
            while (bits == 0 && !end) {
                if (slice != null) {
                    if (!slice.more()) return false;
                    slice.meter().charge(1);
                }
                if (row == 256) {
                    if (!sections.hasNext()) { end = true; break; }
                    long section = sections.nextLong();
                    data = points.getChunk(section);
                    if (data == null || data.length != 256)
                        throw new CancellationException("选区区段已变化");
                    x = class_2338.method_10061(section) << 4;
                    y = class_2338.method_10071(section) << 4;
                    z = class_2338.method_10083(section) << 4;
                    row = 0;
                }
                bits = Short.toUnsignedInt(data[row++]);
            }
            return true;
        }

        public boolean hasNext() { prepare(null); return !end; }
        public P next() {
            if (!hasNext()) throw new NoSuchElementException();
            int bit = Integer.numberOfTrailingZeros(bits);
            bits &= bits - 1;
            return new P(x + bit, y + ((row - 1) & 15), z + ((row - 1) >> 4));
        }
    }
}
