package textconsole.ui.tabs;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Button;
import com.googlecode.lanterna.gui2.Component;
import com.googlecode.lanterna.gui2.Interactable;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.TextBox;
import textconsole.jmx.Snapshot;
import textconsole.jmx.VMConnection;
import textconsole.jmx.VMMonitor;
import textconsole.ui.Ui;
import textconsole.util.Fmt;

import java.lang.management.RuntimeMXBean;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** VM Summary: the same sections JConsole shows (VM, threads, classes, memory, OS, arguments, paths). */
public class VMSummaryTab implements Tab {

    private record StaticInfo(String vmName, String vmVendor, String vmVersion, String name, String specVersion,
                              long startTime, String jit, List<String> args, String classPath, String libraryPath,
                              String bootClassPath, String javaHome, String javaVersion) {}

    private final VMMonitor monitor;
    private final Panel root = new Panel(new BorderLayout());
    private final TextBox text = Ui.readOnlyText(new TerminalSize(60, 10));
    private volatile StaticInfo info;
    private boolean loading;

    public VMSummaryTab(VMMonitor m) {
        this.monitor = m;
        root.addComponent(Ui.hbox(
                new Button("Refresh", () -> { info = null; monitor.pollNow(); loadStatic(); }),
                new Button("System Properties...", this::showSystemProperties)), BorderLayout.Location.TOP);
        root.addComponent(Ui.titled("VM Summary", text), BorderLayout.Location.CENTER);
        text.setText("Loading...");
    }

    @Override
    public String title() {
        return "VM Summary";
    }

    @Override
    public Component component() {
        return root;
    }

    @Override
    public Interactable defaultFocus() {
        return text;
    }

    /** Static info must be re-read after a reconnect. */
    public void invalidateStatic() {
        info = null;
    }

    private void loadStatic() {
        if (loading) return;
        loading = true;
        Ui.async(() -> {
            VMConnection c = monitor.connection();
            RuntimeMXBean rt = c.runtime();
            String boot = "";
            try {
                if (rt.isBootClassPathSupported()) boot = rt.getBootClassPath();
            } catch (UnsupportedOperationException ignored) { }
            String jit = c.compilation() == null ? null : c.compilation().getName();
            Map<String, String> props = rt.getSystemProperties();
            return new StaticInfo(rt.getVmName(), rt.getVmVendor(), rt.getVmVersion(), rt.getName(), rt.getSpecVersion(),
                    rt.getStartTime(), jit, rt.getInputArguments(), rt.getClassPath(), rt.getLibraryPath(), boot,
                    props.getOrDefault("java.home", ""), props.getOrDefault("java.version", ""));
        }, si -> {
            loading = false;
            info = si;
            if (monitor.last() != null) update(monitor.last());
        }, err -> {
            loading = false;
            text.setText("Unable to read VM information: " + Fmt.error(err));
        });
    }

    @Override
    public void update(Snapshot s) {
        if (info == null) {
            loadStatic();
            return;
        }
        Ui.setTextKeepPosition(text, render(s, info));
    }

    private String render(Snapshot s, StaticInfo i) {
        StringBuilder sb = new StringBuilder();
        String sep = textconsole.ui.Glyphs.rule(78) + "\n";
        sb.append("Summary\n").append(sep);
        kv(sb, "Connection name", monitor.connection().spec().displayName());
        kv(sb, "Virtual Machine", i.vmName() + " version " + i.vmVersion());
        kv(sb, "Vendor", i.vmVendor());
        kv(sb, "Name", i.name());
        kv(sb, "Java version", i.javaVersion() + " (spec " + i.specVersion() + ")");
        kv(sb, "Java home", i.javaHome());
        kv(sb, "VM start time", Fmt.dateTime(i.startTime()));
        kv(sb, "Uptime", Fmt.duration(s.uptime()));
        kv(sb, "Process CPU time", Fmt.nanosAsSeconds(s.processCpuTime()));
        if (i.jit() != null) kv(sb, "JIT compiler", i.jit());
        if (s.totalCompileTime() >= 0) kv(sb, "Total compile time", Fmt.seconds(s.totalCompileTime()));
        sb.append('\n');

        sb.append("Threads\n").append(sep);
        kv(sb, "Live threads", Fmt.count(s.liveThreads()));
        kv(sb, "Peak", Fmt.count(s.peakThreads()));
        kv(sb, "Daemon threads", Fmt.count(s.daemonThreads()));
        kv(sb, "Total threads started", Fmt.count(s.totalStartedThreads()));
        sb.append('\n');

        sb.append("Classes\n").append(sep);
        kv(sb, "Current classes loaded", Fmt.count(s.loadedClasses()));
        kv(sb, "Total classes loaded", Fmt.count(s.totalLoadedClasses()));
        kv(sb, "Total classes unloaded", Fmt.count(s.unloadedClasses()));
        sb.append('\n');

        sb.append("Memory\n").append(sep);
        kv(sb, "Current heap size", Fmt.kbytes(s.heap().getUsed()));
        kv(sb, "Maximum heap size", s.heap().getMax() < 0 ? "undefined" : Fmt.kbytes(s.heap().getMax()));
        kv(sb, "Committed memory", Fmt.kbytes(s.heap().getCommitted()));
        kv(sb, "Current non-heap size", Fmt.kbytes(s.nonHeap().getUsed()));
        kv(sb, "Committed non-heap", Fmt.kbytes(s.nonHeap().getCommitted()));
        kv(sb, "Pending finalization", s.pendingFinalization() + " objects");
        for (Snapshot.Gc gc : s.collectors()) {
            kv(sb, "Garbage collector", "Name = '" + gc.name() + "', Collections = " + Fmt.count(gc.count())
                    + ", Total time spent = " + Fmt.seconds(gc.time()));
        }
        sb.append('\n');

        Snapshot.OsInfo os = s.os();
        sb.append("Operating System\n").append(sep);
        kv(sb, "Operating System", os.name() + " " + os.version());
        kv(sb, "Architecture", os.arch());
        kv(sb, "Number of processors", String.valueOf(os.processors()));
        if (os.systemLoad() >= 0) kv(sb, "System load average", String.format(java.util.Locale.ROOT, "%.2f", os.systemLoad()));
        if (os.systemCpuLoad() >= 0) kv(sb, "System CPU load", Fmt.percent(os.systemCpuLoad() * 100));
        if (os.committedVirtual() >= 0) kv(sb, "Committed virtual memory", Fmt.kbytes(os.committedVirtual()));
        if (os.totalPhysical() >= 0) kv(sb, "Total physical memory", Fmt.kbytes(os.totalPhysical()));
        if (os.freePhysical() >= 0) kv(sb, "Free physical memory", Fmt.kbytes(os.freePhysical()));
        if (os.totalSwap() >= 0) kv(sb, "Total swap space", Fmt.kbytes(os.totalSwap()));
        if (os.freeSwap() >= 0) kv(sb, "Free swap space", Fmt.kbytes(os.freeSwap()));
        sb.append('\n');

        sb.append("VM arguments\n").append(sep);
        if (i.args().isEmpty()) sb.append("  (none)\n");
        for (String a : i.args()) sb.append("  ").append(a).append('\n');
        sb.append('\n');
        String ps = os.name().toLowerCase(java.util.Locale.ROOT).contains("windows") ? ";" : ":";
        path(sb, "Class path", i.classPath(), ps);
        path(sb, "Library path", i.libraryPath(), ps);
        if (!i.bootClassPath().isEmpty()) path(sb, "Boot class path", i.bootClassPath(), ps);
        return sb.toString();
    }

    private static void kv(StringBuilder sb, String k, String v) {
        sb.append("  ").append(Fmt.pad(k + ":", 28)).append(v).append('\n');
    }

    private static void path(StringBuilder sb, String title, String path, String sep) {
        sb.append(title).append('\n').append(textconsole.ui.Glyphs.rule(78)).append('\n');
        if (path.isEmpty()) sb.append("  (empty)\n");
        else for (String p : path.split(java.util.regex.Pattern.quote(sep))) sb.append("  ").append(p).append('\n');
        sb.append('\n');
    }

    private void showSystemProperties() {
        Ui.async(() -> new TreeMap<>(monitor.connection().runtime().getSystemProperties()), props -> {
            StringBuilder sb = new StringBuilder();
            int w = 0;
            for (String k : props.keySet()) w = Math.max(w, k.length());
            w = Math.min(w, 40);
            for (var e : props.entrySet()) {
                String v = e.getValue().replace("\r", "\\r").replace("\n", "\\n");
                sb.append(Fmt.pad(e.getKey(), w)).append(" = ").append(v).append('\n');
            }
            Ui.showText("System Properties", sb.toString());
        });
    }
}
