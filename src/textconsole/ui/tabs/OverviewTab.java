package textconsole.ui.tabs;

import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Component;
import com.googlecode.lanterna.gui2.Interactable;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.Panel;
import textconsole.jmx.Snapshot;
import textconsole.jmx.VMMonitor;
import textconsole.ui.ChartComponent;
import textconsole.ui.ChartComponent.Series;
import textconsole.ui.ChartComponent.Style;
import textconsole.ui.ChartComponent.Unit;
import textconsole.ui.Ui;

import java.util.List;

/** Overview: heap memory, threads, classes and CPU usage charts. */
public class OverviewTab implements Tab {

    private final Panel root = new Panel(new BorderLayout());
    private final ChartComponent heap = new ChartComponent(null, Unit.BYTES);
    private final ChartComponent threads = new ChartComponent(null, Unit.COUNT);
    private final ChartComponent classes = new ChartComponent(null, Unit.COUNT);
    private final ChartComponent cpu = new ChartComponent(null, Unit.PERCENT);
    private final TimeRangeCombo range;

    public OverviewTab(VMMonitor m) {
        heap.setSeries(List.of(
                new Series("Used", m.heap.used(), TextColor.ANSI.BLUE, '#', Style.AREA),
                new Series("Committed", m.heap.committed(), TextColor.ANSI.RED, '-', Style.LINE)));
        threads.setSeries(List.of(
                new Series("Live threads", m.liveThreads, TextColor.ANSI.BLUE, '*', Style.LINE),
                new Series("Peak", m.peakThreads, TextColor.ANSI.RED, '-', Style.LINE)));
        classes.setSeries(List.of(
                new Series("Loaded", m.loadedClasses, TextColor.ANSI.BLUE, '*', Style.LINE)));
        cpu.setSeries(List.of(
                new Series("CPU Usage", m.cpuUsage, TextColor.ANSI.BLUE, '#', Style.AREA)));
        cpu.setEmptyText("Collecting CPU data...");

        range = new TimeRangeCombo(heap, threads, classes, cpu);
        root.addComponent(Ui.hbox(new Label("Time Range:"), range), BorderLayout.Location.TOP);

        Panel grid = new Panel(Ui.grid(2));
        grid.addComponent(Ui.titled("Heap Memory Usage", heap), Ui.fillGrid());
        grid.addComponent(Ui.titled("Threads", threads), Ui.fillGrid());
        grid.addComponent(Ui.titled("Classes", classes), Ui.fillGrid());
        grid.addComponent(Ui.titled("CPU Usage", cpu), Ui.fillGrid());
        root.addComponent(grid, BorderLayout.Location.CENTER);
    }

    @Override
    public String title() {
        return "Overview";
    }

    @Override
    public Component component() {
        return root;
    }

    @Override
    public Interactable defaultFocus() {
        return range;
    }

    @Override
    public void update(Snapshot s) {
        heap.refresh();
        threads.refresh();
        classes.refresh();
        cpu.refresh();
    }
}
