package textconsole.ui.tabs;

import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Button;
import com.googlecode.lanterna.gui2.CheckBox;
import com.googlecode.lanterna.gui2.ComboBox;
import com.googlecode.lanterna.gui2.Component;
import com.googlecode.lanterna.gui2.GridLayout;
import com.googlecode.lanterna.gui2.Interactable;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.dialogs.TextInputDialog;
import textconsole.jmx.Snapshot;
import textconsole.jmx.VMMonitor;
import textconsole.ui.BarChartComponent;
import textconsole.ui.ChartComponent;
import textconsole.ui.ChartComponent.Series;
import textconsole.ui.ChartComponent.Style;
import textconsole.ui.ChartComponent.Unit;
import textconsole.ui.Ui;
import textconsole.util.Fmt;

import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.List;

/** Memory: per area / per pool chart, details, GC button and the pool bar chart. */
public class MemoryTab implements Tab {

    private static final String HEAP = "Heap Memory Usage";
    private static final String NON_HEAP = "Non-Heap Memory Usage";
    private static final String POOL_PREFIX = "Memory Pool \"";

    private final VMMonitor monitor;
    private final Panel root = new Panel(new BorderLayout());
    private final ComboBox<String> chartSelect = new ComboBox<>(HEAP, NON_HEAP);
    private final ChartComponent chart = new ChartComponent(null, Unit.BYTES);
    private final Label details = new Label("");
    private final BarChartComponent bars = new BarChartComponent();
    private final CheckBox verbose = new CheckBox("Verbose GC");
    private final Button thresholdButton;
    private final Button resetPeakButton;
    private List<String> knownPools = List.of();
    /** Verbose state the VM last reported; the checkbox listener only acts on a real change. */
    private Boolean vmVerbose;

    public MemoryTab(VMMonitor m) {
        this.monitor = m;
        chartSelect.setReadOnly(true);
        chartSelect.setPreferredSize(new com.googlecode.lanterna.TerminalSize(34, 1));
        chartSelect.setDropDownNumberOfRows(12);
        chartSelect.addListener((sel, prev, byUser) -> selectionChanged());
        TimeRangeCombo range = new TimeRangeCombo(chart);
        Button gc = new Button("Perform GC", this::performGc);
        thresholdButton = new Button("Usage Threshold...", this::setThreshold);
        resetPeakButton = new Button("Reset Peak", this::resetPeak);
        verbose.addListener(checked -> {
            if (vmVerbose == null || checked == vmVerbose) return; // programmatic sync, not a user change
            Ui.async(() -> { monitor.connection().memory().setVerbose(checked); return null; }, x -> monitor.pollNow());
        });

        Panel top = Ui.hbox(new Label("Chart:"), chartSelect, new Label("Time Range:"), range, gc,
                thresholdButton, resetPeakButton, verbose);
        root.addComponent(top, BorderLayout.Location.TOP);
        root.addComponent(Ui.titled(HEAP, chart), BorderLayout.Location.CENTER);

        Panel bottom = new Panel(Ui.grid(2));
        // compact, fixed-width details; the pool bars get all the remaining width
        details.setLabelWidth(DETAILS_WIDTH);
        bottom.addComponent(Ui.titled("Details", details),
                GridLayout.createLayoutData(GridLayout.Alignment.FILL, GridLayout.Alignment.FILL, false, true));
        bottom.addComponent(Ui.titled("Memory Pools", bars), Ui.fillGrid());
        root.addComponent(bottom, BorderLayout.Location.BOTTOM);
        selectionChanged();
    }

    private String selectedPool() {
        String s = chartSelect.getSelectedItem();
        if (s != null && s.startsWith(POOL_PREFIX)) return s.substring(POOL_PREFIX.length(), s.length() - 1);
        return null;
    }

    private void selectionChanged() {
        String sel = chartSelect.getSelectedItem();
        VMMonitor.MemorySeries ms;
        if (NON_HEAP.equals(sel)) ms = monitor.nonHeap;
        else if (selectedPool() != null) ms = monitor.poolSeries(selectedPool());
        else ms = monitor.heap;
        if (ms != null) {
            chart.setSeries(List.of(
                    new Series("Used", ms.used(), TextColor.ANSI.BLUE, '#', Style.AREA),
                    new Series("Committed", ms.committed(), TextColor.ANSI.RED, '-', Style.LINE)));
        } else {
            chart.setSeries(List.of());
        }
        if (chart.getParent() instanceof com.googlecode.lanterna.gui2.Border b) {
            b.setComponent(null);
            Component replacement = Ui.titled(sel == null ? HEAP : sel, chart);
            root.removeComponent(b);
            root.addComponent(replacement, BorderLayout.Location.CENTER);
        }
        bars.setHighlighted(selectedPool());
        thresholdButton.setEnabled(selectedPool() != null);
        resetPeakButton.setEnabled(selectedPool() != null);
        Snapshot last = monitor.last();
        if (last != null) update(last);
    }

    private MemoryPoolMXBean poolBean(String name) {
        for (MemoryPoolMXBean p : monitor.connection().pools()) {
            if (p.getName().equals(name)) return p;
        }
        throw new IllegalStateException("Memory pool not found: " + name);
    }

    private void performGc() {
        Ui.async(() -> { monitor.connection().memory().gc(); return null; }, x -> monitor.pollNow());
    }

    private void resetPeak() {
        String pool = selectedPool();
        if (pool == null) return;
        Ui.async(() -> { poolBean(pool).resetPeakUsage(); return null; }, x -> monitor.pollNow());
    }

    private void setThreshold() {
        String pool = selectedPool();
        if (pool == null) return;
        Snapshot.Pool p = monitor.last() == null ? null : monitor.last().pool(pool);
        if (p != null && !p.usageThresholdSupported()) {
            Ui.message("Usage Threshold", "Pool \"" + pool + "\" does not support usage thresholds.");
            return;
        }
        String cur = p == null ? "0" : String.valueOf(Math.max(0, p.usageThreshold()));
        String in = TextInputDialog.showDialog(Ui.gui(), "Usage Threshold",
                "Usage threshold for \"" + pool + "\" in bytes (0 disables):", cur);
        if (in == null) return;
        long v;
        try {
            v = Long.parseLong(in.trim().replace(",", "").replace("_", ""));
        } catch (NumberFormatException e) {
            Ui.message("Usage Threshold", "Not a number: " + in);
            return;
        }
        Ui.async(() -> { poolBean(pool).setUsageThreshold(v); return null; }, x -> monitor.pollNow());
    }

    @Override
    public String title() {
        return "Memory";
    }

    @Override
    public Component component() {
        return root;
    }

    @Override
    public Interactable defaultFocus() {
        return chartSelect;
    }

    @Override
    public void update(Snapshot s) {
        // keep the chart selector in sync with the pools the VM reports
        List<String> names = new ArrayList<>();
        for (Snapshot.Pool p : s.pools()) names.add(p.name());
        if (!names.equals(knownPools)) {
            knownPools = names;
            String sel = chartSelect.getSelectedItem();
            while (chartSelect.getItemCount() > 2) chartSelect.removeItem(2);
            for (String n : names) chartSelect.addItem(POOL_PREFIX + n + "\"");
            if (sel != null) {
                for (int i = 0; i < chartSelect.getItemCount(); i++) {
                    if (chartSelect.getItem(i).equals(sel)) { chartSelect.setSelectedIndex(i); break; }
                }
            }
            if (selectedPool() != null && monitor.poolSeries(selectedPool()) != null && chart.getSeries().isEmpty()) {
                selectionChanged();
                return;
            }
        }
        vmVerbose = s.memoryVerbose();
        if (verbose.isChecked() != vmVerbose) verbose.setChecked(vmVerbose);

        chart.refresh();
        bars.setPools(s.pools());
        details.setText(detailsText(s));
    }

    private String detailsText(Snapshot s) {
        StringBuilder sb = new StringBuilder();
        String pool = selectedPool();
        MemoryUsage u;
        Snapshot.Pool p = null;
        if (pool != null) {
            p = s.pool(pool);
            u = p == null ? null : p.usage();
        } else if (NON_HEAP.equals(chartSelect.getSelectedItem())) {
            u = s.nonHeap();
        } else {
            u = s.heap();
        }
        row(sb, "Time", Fmt.time(s.time()));
        if (u != null) {
            row(sb, "Used", Fmt.bytes(u.getUsed()));
            row(sb, "Committed", Fmt.bytes(u.getCommitted()));
            row(sb, "Max", u.getMax() < 0 ? "undefined" : Fmt.bytes(u.getMax()));
        }
        if (p != null) {
            if (p.peak() != null) row(sb, "Peak", Fmt.bytes(p.peak().getUsed()));
            if (p.usageThresholdSupported()) {
                row(sb, "Threshold", (p.usageThreshold() > 0 ? Fmt.bytes(p.usageThreshold()) : "not set")
                        + ", hit " + p.usageThresholdCount() + "x");
            }
            if (p.collectionUsage() != null) row(sb, "After GC", Fmt.bytes(p.collectionUsage().getUsed()));
            if (p.collectionThresholdSupported() && p.collectionUsageThreshold() > 0) {
                row(sb, "GC thresh.", Fmt.bytes(p.collectionUsageThreshold())
                        + ", hit " + p.collectionUsageThresholdCount() + "x");
            }
            row(sb, "Type", p.type() == java.lang.management.MemoryType.HEAP ? "heap" : "non-heap");
            row(sb, "Managers", shortGc(String.join(", ", p.managers())));
        } else if (u == s.heap()) {
            row(sb, "Pending", s.pendingFinalization() + " objects");
        }
        boolean firstGc = true;
        for (Snapshot.Gc gc : s.collectors()) {
            if (pool != null && !gc.pools().contains(pool)) continue;
            String line = String.format(java.util.Locale.ROOT, "%.3fs %s (%,d)", gc.time() / 1000.0, shortGc(gc.name()), gc.count());
            row(sb, firstGc ? "GC" : "", line);
            firstGc = false;
        }
        return sb.toString().stripTrailing();
    }

    /** Width of the Details panel's text, in columns. */
    private static final int DETAILS_WIDTH = 40;
    private static final int KEY_WIDTH = 11;

    /** "G1 Young Generation" -> "G1 Young Gen". */
    private static String shortGc(String name) {
        return name.replace(" Generation", " Gen");
    }

    private static void row(StringBuilder sb, String k, String v) {
        sb.append(Fmt.pad(k.isEmpty() ? "" : k + ":", KEY_WIDTH))
                .append(Fmt.trunc(v, DETAILS_WIDTH - KEY_WIDTH)).append('\n');
    }
}
