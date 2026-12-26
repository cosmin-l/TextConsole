package textconsole.ui;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.BasicWindow;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Button;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.Window;
import textconsole.model.TimeSeries;
import textconsole.util.Fmt;

import javax.management.MBeanServerConnection;
import javax.management.ObjectName;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Plots a numeric MBean attribute over time (JConsole: double-click a numeric attribute value). */
public final class AttributePlotWindow {
    private AttributePlotWindow() {}

    public static void show(MBeanServerConnection mbsc, ObjectName name, String attribute, long intervalMs) {
        TimeSeries ts = new TimeSeries(attribute);
        boolean bytes = attribute.toLowerCase().contains("size") || attribute.toLowerCase().contains("bytes")
                || attribute.toLowerCase().contains("memory");
        ChartComponent chart = new ChartComponent(null, bytes ? ChartComponent.Unit.BYTES : ChartComponent.Unit.COUNT);
        chart.setSeries(List.of(new ChartComponent.Series(attribute, ts, TextColor.ANSI.BLUE, '*', ChartComponent.Style.LINE)));
        chart.setRange(textconsole.model.TimeRange.ALL);
        Label status = new Label("");

        TerminalSize ss = Ui.screenSize();
        BasicWindow win = new BasicWindow("Plot: " + name.getKeyPropertyListString() + " / " + attribute);
        win.setHints(List.of(Window.Hint.MODAL, Window.Hint.CENTERED));
        chart.setPreferredSize(new TerminalSize(Math.max(40, ss.getColumns() - 12), Math.max(8, ss.getRows() - 12)));

        ScheduledExecutorService ses = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "attribute-plot");
            t.setDaemon(true);
            return t;
        });
        ses.scheduleWithFixedDelay(() -> {
            try {
                Object v = mbsc.getAttribute(name, attribute);
                if (v instanceof Number n) {
                    ts.add(System.currentTimeMillis(), n.doubleValue());
                    Ui.later(() -> {
                        chart.refresh();
                        status.setText("Last: " + n + "   samples: " + ts.size() + "   " + Fmt.time(System.currentTimeMillis()));
                    });
                } else {
                    Ui.later(() -> status.setText("Value is not numeric: " + v));
                }
            } catch (Exception e) {
                Ui.later(() -> status.setText("Error: " + Fmt.error(e)));
            }
        }, 0, intervalMs, TimeUnit.MILLISECONDS);

        Panel p = new Panel(new BorderLayout());
        p.addComponent(Ui.titled(attribute, chart), BorderLayout.Location.CENTER);
        p.addComponent(Ui.hbox(status, new Button("Close", win::close)), BorderLayout.Location.BOTTOM);
        win.setComponent(p);
        Ui.closeOnEscape(win);
        try {
            Ui.gui().addWindowAndWait(win);
        } finally {
            ses.shutdownNow();
        }
    }
}
