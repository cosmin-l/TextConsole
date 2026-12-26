package textconsole.jmx;

import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.List;

/** One poll of the dynamic values of a VM. Immutable; handed from the poller to the GUI. */
public record Snapshot(
        long time,
        long uptime,
        long processCpuTime,
        double cpuUsage,
        MemoryUsage heap,
        MemoryUsage nonHeap,
        int pendingFinalization,
        List<Pool> pools,
        List<Gc> collectors,
        int liveThreads,
        int peakThreads,
        int daemonThreads,
        long totalStartedThreads,
        int loadedClasses,
        long totalLoadedClasses,
        long unloadedClasses,
        boolean classVerbose,
        boolean memoryVerbose,
        long totalCompileTime,
        OsInfo os) {

    public record Pool(String name, MemoryType type, MemoryUsage usage, MemoryUsage peak,
                       MemoryUsage collectionUsage, boolean usageThresholdSupported, long usageThreshold,
                       long usageThresholdCount, boolean collectionThresholdSupported,
                       long collectionUsageThreshold, long collectionUsageThresholdCount,
                       List<String> managers) {
        public boolean overThreshold() {
            return usageThresholdSupported && usageThreshold > 0 && usage != null && usage.getUsed() >= usageThreshold;
        }
    }

    public record Gc(String name, long count, long time, List<String> pools) {}

    public record OsInfo(String name, String arch, String version, int processors, double systemLoad,
                         long committedVirtual, long totalPhysical, long freePhysical,
                         long totalSwap, long freeSwap, double systemCpuLoad) {}

    public Pool pool(String name) {
        for (Pool p : pools) if (p.name().equals(name)) return p;
        return null;
    }
}
