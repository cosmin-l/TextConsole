package textconsole.ui.tabs;

import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.CheckBox;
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
import textconsole.util.Fmt;

import java.util.List;

/** Classes: loaded class chart, counters and the "Verbose Output" switch. */
public class ClassesTab implements Tab {

    private final VMMonitor monitor;
    private final Panel root = new Panel(new BorderLayout());
    private final ChartComponent chart = new ChartComponent(null, Unit.COUNT);
    private final Label details = new Label("");
    private final CheckBox verbose = new CheckBox("Verbose Output");
    private final TimeRangeCombo range;
    /** Verbose state the VM last reported; the checkbox listener only acts on a real change. */
    private Boolean vmVerbose;

    public ClassesTab(VMMonitor m) {
        this.monitor = m;
        chart.setSeries(List.of(
                new Series("Loaded", m.loadedClasses, TextColor.ANSI.BLUE, '*', Style.LINE),
                new Series("Total Loaded", m.totalLoadedClasses, TextColor.ANSI.RED, '-', Style.LINE)));
        range = new TimeRangeCombo(chart);
        verbose.addListener(checked -> {
            if (vmVerbose == null || checked == vmVerbose) return; // programmatic sync, not a user change
            Ui.async(() -> { monitor.connection().classLoading().setVerbose(checked); return null; }, x -> monitor.pollNow());
        });
        root.addComponent(Ui.hbox(new Label("Time Range:"), range, verbose), BorderLayout.Location.TOP);
        root.addComponent(Ui.titled("Number of Loaded Classes", chart), BorderLayout.Location.CENTER);
        root.addComponent(Ui.titled("Details", details), BorderLayout.Location.BOTTOM);
    }

    @Override
    public String title() {
        return "Classes";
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
        chart.refresh();
        vmVerbose = s.classVerbose();
        if (verbose.isChecked() != vmVerbose) verbose.setChecked(vmVerbose);
        details.setText(
                Fmt.pad("Time:", 26) + Fmt.dateTime(s.time()) + "\n" +
                Fmt.pad("Current classes loaded:", 26) + Fmt.count(s.loadedClasses()) + "\n" +
                Fmt.pad("Total classes loaded:", 26) + Fmt.count(s.totalLoadedClasses()) + "\n" +
                Fmt.pad("Total classes unloaded:", 26) + Fmt.count(s.unloadedClasses()));
    }
}
