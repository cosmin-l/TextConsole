package textconsole.ui.tabs;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Button;
import com.googlecode.lanterna.gui2.Component;
import com.googlecode.lanterna.gui2.Interactable;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.TextBox;
import textconsole.jmx.Snapshot;
import textconsole.jmx.VMMonitor;
import textconsole.ui.ChartComponent;
import textconsole.ui.ChartComponent.Series;
import textconsole.ui.ChartComponent.Style;
import textconsole.ui.ChartComponent.Unit;
import textconsole.ui.SelectTable;
import textconsole.ui.Ui;
import textconsole.util.Fmt;

import java.lang.management.LockInfo;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Threads: thread count chart, thread list, per-thread details/stack trace and deadlock detection. */
public class ThreadsTab implements Tab {

    private record Row(long id, String name, String state) {}

    private final VMMonitor monitor;
    private final Panel root = new Panel(new BorderLayout());
    private final ChartComponent chart = new ChartComponent(null, Unit.COUNT);
    private final SelectTable<String> table = new SelectTable<>("Name", "State");
    private final TextBox details = Ui.readOnlyText(new TerminalSize(40, 5));
    private final TextBox filter = new TextBox(new TerminalSize(20, 1));
    private final Label countLabel = new Label("");
    private volatile List<Row> rows = List.of();
    private final AtomicBoolean listLoading = new AtomicBoolean();
    private final AtomicBoolean detailsLoading = new AtomicBoolean();
    private long shownId = -1;
    private Boolean monitorsSupported, synchronizersSupported;

    public ThreadsTab(VMMonitor m) {
        this.monitor = m;
        chart.setSeries(List.of(
                new Series("Live threads", m.liveThreads, TextColor.ANSI.BLUE, '*', Style.LINE),
                new Series("Peak", m.peakThreads, TextColor.ANSI.RED, '-', Style.LINE),
                new Series("Daemon", m.daemonThreads, TextColor.ANSI.GREEN, '.', Style.LINE)));
        TimeRangeCombo range = new TimeRangeCombo(chart);
        filter.setTextChangeListener((text, byUser) -> applyRows());
        table.setOnSelectionChanged(this::loadDetails);
        table.setSelectAction(this::loadDetails);

        Panel top = Ui.hbox(new Label("Time Range:"), range,
                new Button("Detect Deadlock", this::detectDeadlock),
                new Button("Thread Dump", this::threadDump),
                new Label("Filter:"), filter, countLabel);
        root.addComponent(top, BorderLayout.Location.TOP);

        Panel center = new Panel(Ui.grid(1));
        center.addComponent(Ui.titled("Number of Threads", chart), Ui.fillGrid());
        Panel lower = new Panel(Ui.grid(2));
        lower.addComponent(Ui.titled("Threads  (Enter/arrows = details)", table), Ui.fillGrid());
        lower.addComponent(Ui.titled("Thread Details", details), Ui.fillGrid());
        center.addComponent(lower, Ui.fillGrid());
        root.addComponent(center, BorderLayout.Location.CENTER);
        details.setText("Select a thread to view its stack trace.");
    }

    @Override
    public String title() {
        return "Threads";
    }

    @Override
    public Component component() {
        return root;
    }

    @Override
    public Interactable defaultFocus() {
        return table;
    }

    @Override
    public void update(Snapshot s) {
        chart.refresh();
        refreshList();
        if (shownId >= 0) loadDetails(shownId);
    }

    private ThreadMXBean bean() {
        return monitor.connection().threads();
    }

    private void refreshList() {
        if (!listLoading.compareAndSet(false, true)) return;
        Ui.async(() -> {
            long[] ids = bean().getAllThreadIds();
            ThreadInfo[] infos = bean().getThreadInfo(ids);
            List<Row> out = new ArrayList<>();
            for (ThreadInfo ti : infos) {
                if (ti != null) out.add(new Row(ti.getThreadId(), ti.getThreadName(), ti.getThreadState().toString()));
            }
            return out;
        }, list -> {
            listLoading.set(false);
            rows = list;
            applyRows();
        }, err -> listLoading.set(false));
    }

    private List<Row> visibleRows() {
        String f = filter.getText().trim().toLowerCase(Locale.ROOT);
        if (f.isEmpty()) return rows;
        List<Row> out = new ArrayList<>();
        for (Row r : rows) if (r.name().toLowerCase(Locale.ROOT).contains(f)) out.add(r);
        return out;
    }

    private void applyRows() {
        Row selected = selectedRow();
        List<Row> vis = visibleRows();
        List<List<String>> data = new ArrayList<>();
        for (Row r : vis) data.add(List.of(r.name(), r.state()));
        table.setRows(data);
        // keep the same thread selected even if rows moved
        if (selected != null) {
            for (int i = 0; i < vis.size(); i++) {
                if (vis.get(i).id() == selected.id()) {
                    if (table.getSelectedRow() != i) table.setSelectedRow(i);
                    break;
                }
            }
        }
        countLabel.setText(vis.size() + "/" + rows.size() + " threads");
        if (shownId < 0 && !vis.isEmpty() && table.isFocused()) loadDetails();
    }

    private Row selectedRow() {
        List<Row> vis = visibleRows();
        int i = table.getSelectedRow();
        return i >= 0 && i < vis.size() ? vis.get(i) : null;
    }

    private void loadDetails() {
        Row r = selectedRow();
        if (r != null) loadDetails(r.id());
    }

    private void loadDetails(long id) {
        if (!detailsLoading.compareAndSet(false, true)) return;
        boolean switched = id != shownId;
        shownId = id;
        Ui.async(() -> {
            ThreadMXBean b = bean();
            if (monitorsSupported == null) {
                monitorsSupported = b.isObjectMonitorUsageSupported();
                synchronizersSupported = b.isSynchronizerUsageSupported();
            }
            ThreadInfo[] ti = b.getThreadInfo(new long[]{id}, monitorsSupported, synchronizersSupported);
            if (ti.length == 0 || ti[0] == null) return "Thread " + id + " is no longer alive.";
            StringBuilder sb = new StringBuilder(format(ti[0]));
            try {
                long cpu = b.isThreadCpuTimeSupported() && b.isThreadCpuTimeEnabled() ? b.getThreadCpuTime(id) : -1;
                if (cpu >= 0) sb.insert(0, "CPU time: " + Fmt.nanosAsSeconds(cpu) + "\n");
                var hs = monitor.connection().hotspotThreads();
                if (hs != null && hs.isThreadAllocatedMemorySupported() && hs.isThreadAllocatedMemoryEnabled()) {
                    long alloc = hs.getThreadAllocatedBytes(id);
                    if (alloc >= 0) sb.insert(0, "Allocated: " + Fmt.bytes(alloc) + "\n");
                }
            } catch (Exception ignored) { }
            return sb.toString();
        }, text -> {
            detailsLoading.set(false);
            if (switched) {
                details.setText(text);
                details.setCaretPosition(0, 0);
            } else {
                Ui.setTextKeepPosition(details, text);
            }
        }, err -> {
            detailsLoading.set(false);
            details.setText("Error: " + Fmt.error(err));
        });
    }

    /** Formats a ThreadInfo the way JConsole's thread detail panel does. */
    static String format(ThreadInfo ti) {
        StringBuilder sb = new StringBuilder();
        sb.append("Name: ").append(ti.getThreadName()).append('\n');
        sb.append("Id: ").append(ti.getThreadId())
                .append(ti.isDaemon() ? "  (daemon)" : "")
                .append("  Priority: ").append(ti.getPriority()).append('\n');
        sb.append("State: ").append(ti.getThreadState());
        if (ti.getLockName() != null) sb.append(" on ").append(ti.getLockName());
        if (ti.getLockOwnerName() != null) {
            sb.append(" owned by: ").append(ti.getLockOwnerName()).append(" (id ").append(ti.getLockOwnerId()).append(')');
        }
        if (ti.isSuspended()) sb.append(" (suspended)");
        if (ti.isInNative()) sb.append(" (in native)");
        sb.append('\n');
        sb.append("Total blocked: ").append(ti.getBlockedCount());
        if (ti.getBlockedTime() >= 0) sb.append(" (").append(ti.getBlockedTime()).append(" ms)");
        sb.append("  Total waited: ").append(ti.getWaitedCount());
        if (ti.getWaitedTime() >= 0) sb.append(" (").append(ti.getWaitedTime()).append(" ms)");
        sb.append("\n\nStack trace:\n");
        StackTraceElement[] st = ti.getStackTrace();
        MonitorInfo[] monitors = ti.getLockedMonitors();
        for (int i = 0; i < st.length; i++) {
            sb.append(st[i]).append('\n');
            if (i == 0 && ti.getLockInfo() != null) {
                String verb = switch (ti.getThreadState()) {
                    case BLOCKED -> "   - blocked on ";
                    case WAITING, TIMED_WAITING -> "   - waiting on ";
                    default -> "   - parking to wait for ";
                };
                sb.append(verb).append(ti.getLockInfo()).append('\n');
            }
            if (monitors != null) {
                for (MonitorInfo mi : monitors) {
                    if (mi.getLockedStackDepth() == i) sb.append("   - locked ").append(mi).append('\n');
                }
            }
        }
        if (st.length == 0) sb.append("(no stack trace available)\n");
        LockInfo[] syncs = ti.getLockedSynchronizers();
        if (syncs != null && syncs.length > 0) {
            sb.append("\nLocked ownable synchronizers:\n");
            for (LockInfo li : syncs) sb.append("   - ").append(li).append('\n');
        }
        return sb.toString();
    }

    private void detectDeadlock() {
        Ui.async(() -> {
            ThreadMXBean b = bean();
            long[] ids = b.isSynchronizerUsageSupported() ? b.findDeadlockedThreads() : b.findMonitorDeadlockedThreads();
            if (ids == null || ids.length == 0) return null;
            ThreadInfo[] infos = b.getThreadInfo(ids, b.isObjectMonitorUsageSupported(), b.isSynchronizerUsageSupported());
            StringBuilder sb = new StringBuilder();
            sb.append(ids.length).append(" deadlocked threads detected:\n\n");
            int n = 1;
            for (ThreadInfo ti : infos) {
                if (ti == null) continue;
                sb.append("========== Deadlocked thread ").append(n++).append(" ==========\n");
                sb.append(format(ti)).append('\n');
            }
            return sb.toString();
        }, text -> {
            if (text == null) Ui.message("Detect Deadlock", "No deadlock detected");
            else Ui.showText("Deadlock", text);
        });
    }

    private void threadDump() {
        Ui.async(() -> {
            ThreadMXBean b = bean();
            ThreadInfo[] infos = b.dumpAllThreads(b.isObjectMonitorUsageSupported(), b.isSynchronizerUsageSupported());
            StringBuilder sb = new StringBuilder();
            sb.append("Full thread dump, ").append(infos.length).append(" threads, ")
                    .append(Fmt.dateTime(System.currentTimeMillis())).append("\n\n");
            for (ThreadInfo ti : infos) {
                sb.append(format(ti)).append('\n').append(textconsole.ui.Glyphs.rule(50)).append('\n');
            }
            return sb.toString();
        }, text -> Ui.showText("Thread Dump", text));
    }
}
