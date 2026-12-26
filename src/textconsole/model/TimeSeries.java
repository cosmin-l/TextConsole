package textconsole.model;

import java.util.Arrays;

/**
 * Thread safe, growable time series of (timestamp, value) samples.
 * Samples are appended by the polling thread and read by the GUI thread while drawing.
 */
public final class TimeSeries {
    /** Above this many samples the series is decimated (every other old sample dropped). */
    private static final int MAX_SAMPLES = 400_000;

    private final String name;
    private long[] times = new long[512];
    private double[] values = new double[512];
    private int size;

    public TimeSeries(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    public synchronized void add(long time, double value) {
        if (size == times.length) {
            if (size >= MAX_SAMPLES) {
                decimate();
            } else {
                times = Arrays.copyOf(times, size * 2);
                values = Arrays.copyOf(values, size * 2);
            }
        }
        times[size] = time;
        values[size] = value;
        size++;
    }

    private void decimate() {
        // keep the newest quarter intact, halve the resolution of the rest
        int keepTail = size / 4;
        int head = size - keepTail;
        int w = 0;
        for (int i = 0; i < head; i += 2) {
            times[w] = times[i];
            values[w] = values[i];
            w++;
        }
        System.arraycopy(times, head, times, w, keepTail);
        System.arraycopy(values, head, values, w, keepTail);
        size = w + keepTail;
    }

    public synchronized int size() {
        return size;
    }

    public synchronized boolean isEmpty() {
        return size == 0;
    }

    public synchronized double last() {
        return size == 0 ? Double.NaN : values[size - 1];
    }

    public synchronized long firstTime() {
        return size == 0 ? Long.MAX_VALUE : times[0];
    }

    public synchronized long lastTime() {
        return size == 0 ? Long.MIN_VALUE : times[size - 1];
    }

    public synchronized long[] times() {
        return Arrays.copyOf(times, size);
    }

    public synchronized double[] values() {
        return Arrays.copyOf(values, size);
    }

    /** Value at or before the given time, NaN if none. */
    public synchronized double valueAt(long time) {
        int i = upperBound(time) - 1;
        return i < 0 ? Double.NaN : values[i];
    }

    private int lowerBound(long t) {
        int lo = 0, hi = size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (times[mid] < t) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    private int upperBound(long t) {
        int lo = 0, hi = size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (times[mid] <= t) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    /**
     * Resamples the series into {@code cols} buckets spanning [from, to]. Each bucket holds
     * the maximum sample that fell into it; gaps between known buckets are filled with the
     * previous value so the chart reads as a continuous line. Buckets with no data are NaN.
     */
    public synchronized double[] resample(long from, long to, int cols) {
        double[] out = new double[Math.max(cols, 0)];
        Arrays.fill(out, Double.NaN);
        if (cols <= 0 || size == 0 || to <= from) return out;
        double span = (double) (to - from);
        int start = lowerBound(from);
        int lastCol = -1;
        // carry the value from just before the window into the first column, if any
        if (start > 0 && start < size) {
            out[0] = values[start - 1];
            lastCol = 0;
        }
        for (int i = start; i < size && times[i] <= to; i++) {
            int col = (int) Math.min(cols - 1, Math.floor((times[i] - from) / span * cols));
            if (Double.isNaN(out[col]) || values[i] > out[col]) out[col] = values[i];
            if (lastCol >= 0 && col > lastCol + 1) {
                double fill = out[lastCol];
                for (int c = lastCol + 1; c < col; c++) out[c] = fill;
            }
            lastCol = col;
        }
        return out;
    }

    /** Max value in [from, to], NaN if none. */
    public synchronized double max(long from, long to) {
        double m = Double.NaN;
        int start = Math.max(0, lowerBound(from) - 1);
        for (int i = start; i < size && times[i] <= to; i++) {
            if (Double.isNaN(m) || values[i] > m) m = values[i];
        }
        return m;
    }
}
