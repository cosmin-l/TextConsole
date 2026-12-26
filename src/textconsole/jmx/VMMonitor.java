package textconsole.jmx;

import textconsole.model.TimeSeries;

import javax.management.Attribute;
import javax.management.AttributeList;
import javax.management.ObjectName;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Periodically samples a VM (default every 4 seconds, like JConsole) and records the
 * values into time series used by the charts.
 */
public final class VMMonitor {

    /** used / committed / max series for one memory area. */
    public record MemorySeries(TimeSeries used, TimeSeries committed, TimeSeries max) {
        static MemorySeries create(String name) {
            return new MemorySeries(new TimeSeries(name + " used"), new TimeSeries(name + " committed"),
                    new TimeSeries(name + " max"));
        }

        void add(long t, MemoryUsage u) {
            if (u == null) return;
            used.add(t, u.getUsed());
            committed.add(t, u.getCommitted());
            max.add(t, u.getMax());
        }
    }

    private final VMConnection conn;
    private volatile long intervalMs;
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> task;

    public final MemorySeries heap = MemorySeries.create("Heap");
    public final MemorySeries nonHeap = MemorySeries.create("Non-Heap");
    private final Map<String, MemorySeries> poolSeries = new LinkedHashMap<>();
    public final TimeSeries liveThreads = new TimeSeries("Live threads");
    public final TimeSeries peakThreads = new TimeSeries("Peak");
    public final TimeSeries daemonThreads = new TimeSeries("Daemon threads");
    public final TimeSeries loadedClasses = new TimeSeries("Loaded");
    public final TimeSeries totalLoadedClasses = new TimeSeries("Total loaded");
    public final TimeSeries cpuUsage = new TimeSeries("CPU usage");

    private final List<Consumer<Snapshot>> listeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Throwable>> failureListeners = new CopyOnWriteArrayList<>();
    private volatile Snapshot last;

    private long prevUptime = -1;
    private long prevCpu = -1;
    private int pollsSincePoolRefresh;

    public VMMonitor(VMConnection conn, long intervalMs) {
        this.conn = conn;
        this.intervalMs = intervalMs;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "poller-" + conn.spec().target());
            t.setDaemon(true);
            return t;
        });
    }

    public VMConnection connection() {
        return conn;
    }

    public long intervalMs() {
        return intervalMs;
    }

    public synchronized void setInterval(long ms) {
        this.intervalMs = Math.max(250, ms);
        if (task != null) {
            stop();
            start();
        }
    }

    public void addListener(Consumer<Snapshot> l) { listeners.add(l); }
    public void addFailureListener(Consumer<Throwable> l) { failureListeners.add(l); }

    public Snapshot last() {
        return last;
    }

    public synchronized Map<String, MemorySeries> poolSeries() {
        return new LinkedHashMap<>(poolSeries);
    }

    public synchronized MemorySeries poolSeries(String name) {
        return poolSeries.get(name);
    }

    public synchronized void start() {
        if (task != null) return;
        prevUptime = -1;
        prevCpu = -1;
        task = scheduler.scheduleWithFixedDelay(this::poll, 0, intervalMs, TimeUnit.MILLISECONDS);
    }

    public synchronized void stop() {
        if (task != null) {
            task.cancel(false);
            task = null;
        }
    }

    public void shutdown() {
        stop();
        scheduler.shutdownNow();
    }

    /** Polls once, as soon as possible, on the poller thread. */
    public void pollNow() {
        try {
            scheduler.execute(this::poll);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // monitor already shut down (connection closed or application exiting)
        }
    }

    private void poll() {
        if (!conn.isConnected()) return;
        try {
            Snapshot s = collect();
            record(s);
            last = s;
            for (Consumer<Snapshot> l : listeners) {
                try { l.accept(s); } catch (Exception ignored) { }
            }
        } catch (Throwable t) {
            if (VMConnection.isConnectionFailure(t)) {
                stop();
                conn.markLost();
                for (Consumer<Throwable> l : failureListeners) l.accept(t);
            }
            // other errors (e.g. one attribute unsupported) are ignored for this poll
        }
    }

    private Snapshot collect() throws Exception {
        if (++pollsSincePoolRefresh > 30) { // pools/collectors can appear at runtime
            pollsSincePoolRefresh = 0;
            conn.refreshCollectorsAndPools();
        }
        long now = System.currentTimeMillis();
        MemoryMXBean mem = conn.memory();
        ThreadMXBean thr = conn.threads();

        long uptime = conn.runtime().getUptime();

        OsAttrs osa = readOs();
        long cpuTime = osa.processCpuTime;
        double cpu = -1;
        int nCpus = Math.max(1, osa.info.processors());
        if (cpuTime >= 0 && prevUptime >= 0 && uptime > prevUptime && prevCpu >= 0) {
            long elapsedCpu = cpuTime - prevCpu;
            long elapsedTime = uptime - prevUptime;
            cpu = Math.min(99.9, Math.max(0, elapsedCpu / (elapsedTime * 10000.0 * nCpus)));
        }
        prevUptime = uptime;
        prevCpu = cpuTime;

        List<Snapshot.Pool> pools = new ArrayList<>();
        for (MemoryPoolMXBean p : conn.pools()) {
            try {
                if (!p.isValid()) continue;
                boolean uts = p.isUsageThresholdSupported();
                boolean cts = p.isCollectionUsageThresholdSupported();
                pools.add(new Snapshot.Pool(p.getName(), p.getType(), p.getUsage(), p.getPeakUsage(),
                        p.getCollectionUsage(), uts, uts ? p.getUsageThreshold() : -1,
                        uts ? p.getUsageThresholdCount() : -1, cts,
                        cts ? p.getCollectionUsageThreshold() : -1,
                        cts ? p.getCollectionUsageThresholdCount() : -1,
                        Arrays.asList(p.getMemoryManagerNames())));
            } catch (Exception e) {
                if (VMConnection.isConnectionFailure(e)) throw e;
            }
        }
        List<Snapshot.Gc> gcs = new ArrayList<>();
        for (GarbageCollectorMXBean g : conn.collectors()) {
            try {
                gcs.add(new Snapshot.Gc(g.getName(), g.getCollectionCount(), g.getCollectionTime(),
                        Arrays.asList(g.getMemoryPoolNames())));
            } catch (Exception e) {
                if (VMConnection.isConnectionFailure(e)) throw e;
            }
        }
        long compile = -1;
        try {
            if (conn.compilation() != null && conn.compilation().isCompilationTimeMonitoringSupported()) {
                compile = conn.compilation().getTotalCompilationTime();
            }
        } catch (Exception e) {
            if (VMConnection.isConnectionFailure(e)) throw e;
        }

        return new Snapshot(now, uptime, cpuTime, cpu,
                mem.getHeapMemoryUsage(), mem.getNonHeapMemoryUsage(), mem.getObjectPendingFinalizationCount(),
                List.copyOf(pools), List.copyOf(gcs),
                thr.getThreadCount(), thr.getPeakThreadCount(), thr.getDaemonThreadCount(), thr.getTotalStartedThreadCount(),
                conn.classLoading().getLoadedClassCount(), conn.classLoading().getTotalLoadedClassCount(),
                conn.classLoading().getUnloadedClassCount(), conn.classLoading().isVerbose(), mem.isVerbose(),
                compile, osa.info);
    }

    private record OsAttrs(Snapshot.OsInfo info, long processCpuTime) {}

    private static final String[] OS_ATTRS = {
            "Name", "Arch", "Version", "AvailableProcessors", "SystemLoadAverage", "CommittedVirtualMemorySize",
            "TotalMemorySize", "TotalPhysicalMemorySize", "FreeMemorySize", "FreePhysicalMemorySize",
            "TotalSwapSpaceSize", "FreeSwapSpaceSize", "CpuLoad", "SystemCpuLoad", "ProcessCpuTime"
    };

    /** Reads OS attributes by name in one round trip; works for old and new HotSpot attribute names. */
    private OsAttrs readOs() throws Exception {
        AttributeList list = conn.mbsc().getAttributes(new ObjectName(ManagementFactory.OPERATING_SYSTEM_MXBEAN_NAME), OS_ATTRS);
        Map<String, Object> m = new HashMap<>();
        for (Attribute a : list.asList()) m.put(a.getName(), a.getValue());
        Snapshot.OsInfo info = new Snapshot.OsInfo(
                str(m.get("Name")), str(m.get("Arch")), str(m.get("Version")),
                (int) num(m.get("AvailableProcessors"), 1),
                num(m.get("SystemLoadAverage"), -1),
                (long) num(m.get("CommittedVirtualMemorySize"), -1),
                (long) num(m.getOrDefault("TotalMemorySize", m.get("TotalPhysicalMemorySize")), -1),
                (long) num(m.getOrDefault("FreeMemorySize", m.get("FreePhysicalMemorySize")), -1),
                (long) num(m.get("TotalSwapSpaceSize"), -1),
                (long) num(m.get("FreeSwapSpaceSize"), -1),
                num(m.getOrDefault("CpuLoad", m.get("SystemCpuLoad")), -1));
        return new OsAttrs(info, (long) num(m.get("ProcessCpuTime"), -1));
    }

    private static String str(Object o) {
        return o == null ? "n/a" : o.toString();
    }

    private static double num(Object o, double def) {
        return o instanceof Number n ? n.doubleValue() : def;
    }

    private synchronized void record(Snapshot s) {
        long t = s.time();
        heap.add(t, s.heap());
        nonHeap.add(t, s.nonHeap());
        for (Snapshot.Pool p : s.pools()) {
            poolSeries.computeIfAbsent(p.name(), MemorySeries::create).add(t, p.usage());
        }
        liveThreads.add(t, s.liveThreads());
        peakThreads.add(t, s.peakThreads());
        daemonThreads.add(t, s.daemonThreads());
        loadedClasses.add(t, s.loadedClasses());
        totalLoadedClasses.add(t, s.totalLoadedClasses());
        if (s.cpuUsage() >= 0) cpuUsage.add(t, s.cpuUsage());
    }

    /** All series, for CSV export. */
    public synchronized List<TimeSeries> allSeries() {
        List<TimeSeries> all = new ArrayList<>(List.of(heap.used(), heap.committed(), heap.max(),
                nonHeap.used(), nonHeap.committed(), nonHeap.max()));
        for (MemorySeries ms : poolSeries.values()) all.addAll(List.of(ms.used(), ms.committed(), ms.max()));
        all.addAll(List.of(liveThreads, peakThreads, daemonThreads, loadedClasses, totalLoadedClasses, cpuUsage));
        return all;
    }
}
