package textconsole.ui;

import com.googlecode.lanterna.SGR;
import com.googlecode.lanterna.gui2.BasicWindow;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.Window;
import com.googlecode.lanterna.gui2.WindowListenerAdapter;
import com.googlecode.lanterna.gui2.dialogs.ActionListDialogBuilder;
import com.googlecode.lanterna.gui2.dialogs.TextInputDialog;
import com.googlecode.lanterna.gui2.dialogs.WaitingDialog;
import com.googlecode.lanterna.gui2.menu.Menu;
import com.googlecode.lanterna.gui2.menu.MenuBar;
import com.googlecode.lanterna.gui2.menu.MenuItem;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import textconsole.jmx.ConnectionSpec;
import textconsole.model.TimeSeries;
import textconsole.util.Fmt;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** The full-screen application window: menu bar, current connection's tabs and a status line. */
public class MainWindow extends BasicWindow {

    public static final String TITLE = "TextConsole - Java Monitoring & Management Console";

    private final List<Session> sessions = new ArrayList<>();
    private Session current;
    private final Panel holder = new Panel(new BorderLayout());
    private final Label status = new Label("");
    private final MenuBar menuBar = new MenuBar();
    private long intervalMs;

    public MainWindow(long intervalMs) {
        super(TITLE);
        this.intervalMs = intervalMs;
        setHints(List.of(Window.Hint.FULL_SCREEN));
        buildMenu();
        setMenuBar(menuBar);

        Panel root = new Panel(new BorderLayout());
        root.addComponent(holder, BorderLayout.Location.CENTER);
        status.addStyle(SGR.REVERSE);
        root.addComponent(status, BorderLayout.Location.BOTTOM);
        setComponent(root);
        showWelcome();
        updateStatus();

        addWindowListener(new WindowListenerAdapter() {
            @Override
            public void onInput(Window w, KeyStroke k, AtomicBoolean deliver) {
                if (handleGlobalKey(k)) deliver.set(false);
            }

            @Override
            public void onUnhandledInput(Window w, KeyStroke k, AtomicBoolean handled) {
                if (k.getKeyType() == KeyType.Escape && current != null) {
                    setFocusedInteractable(current.tabBar());
                    handled.set(true);
                }
            }
        });
    }

    // ------------------------------------------------------------------ menu & keys

    private void buildMenu() {
        Menu conn = new Menu("Connection");
        conn.add(new MenuItem("New Connection...    Ctrl+N", this::newConnection));
        conn.add(new MenuItem("Switch Connection... Ctrl+O", this::switchConnection));
        conn.add(new MenuItem("Reconnect            Ctrl+R", this::reconnect));
        conn.add(new MenuItem("Disconnect", this::disconnect));
        conn.add(new MenuItem("Close Connection     Ctrl+W", this::closeCurrent));
        conn.add(new MenuItem("Exit                 Ctrl+Q", this::exit));
        menuBar.add(conn);

        Menu view = new Menu("View");
        String[] names = {"Overview", "Memory", "Threads", "Classes", "VM Summary", "MBeans"};
        for (int i = 0; i < names.length; i++) {
            int idx = i;
            view.add(new MenuItem(Fmt.pad(names[i], 21) + "F" + (i + 1), () -> selectTab(idx)));
        }
        view.add(new MenuItem("Refresh now          Ctrl+U", () -> { if (current != null) current.pollNow(); }));
        view.add(new MenuItem("Update interval...", this::changeInterval));
        view.add(new MenuItem("Save chart data (CSV)...", this::exportCsv));
        menuBar.add(view);

        Menu help = new Menu("Help");
        help.add(new MenuItem("Keyboard shortcuts", this::showKeys));
        help.add(new MenuItem("About TextConsole", this::about));
        menuBar.add(help);
    }

    private boolean handleGlobalKey(KeyStroke k) {
        KeyType t = k.getKeyType();
        switch (t) {
            case F1: selectTab(0); return true;
            case F2: selectTab(1); return true;
            case F3: selectTab(2); return true;
            case F4: selectTab(3); return true;
            case F5: selectTab(4); return true;
            case F6: selectTab(5); return true;
            case F10:
                setFocusedInteractable(menuBar.getMenu(0));
                return true;
            default:
                break;
        }
        if (t == KeyType.Character && k.getCharacter() != null) {
            char c = Character.toLowerCase(k.getCharacter());
            if (k.isAltDown() && c >= '1' && c <= '6') {
                selectTab(c - '1');
                return true;
            }
            if (k.isCtrlDown()) {
                switch (c) {
                    case 'n' -> newConnection();
                    case 'o' -> switchConnection();
                    case 'r' -> reconnect();
                    case 'w' -> closeCurrent();
                    case 'q' -> exit();
                    case 'u' -> { if (current != null) current.pollNow(); }
                    default -> { return false; }
                }
                return true;
            }
        }
        return false;
    }

    private void selectTab(int i) {
        if (current == null) return;
        current.selectTab(i);
        setFocusedInteractable(current.tabBar());
    }

    // ------------------------------------------------------------------ sessions

    private void showWelcome() {
        holder.removeAllComponents();
        String art = String.join("\n",
                "  _____         _    ____                      _      ",
                " |_   _|____  _| |_ / ___|___  _ __  ___  ___ | | ___ ",
                "   | |/ _ \\ \\/ / __| |   / _ \\| '_ \\/ __|/ _ \\| |/ _ \\",
                "   | |  __/>  <| |_| |__| (_) | | | \\__ \\ (_) | |  __/",
                "   |_|\\___/_/\\_\\\\__|\\____\\___/|_| |_|___/\\___/|_|\\___|",
                "",
                "   Java Monitoring & Management Console for the terminal",
                "",
                "   Ctrl+N  New connection (local process or remote JMX)",
                "   F10     Menu            Ctrl+Q  Quit");
        holder.addComponent(new Label(art), BorderLayout.Location.CENTER);
    }

    public void newConnection() {
        ConnectionSpec spec = ConnectionDialog.show();
        if (spec != null) connect(spec);
    }

    public void connect(ConnectionSpec spec) {
        Session s = new Session(spec, intervalMs);
        WaitingDialog wait = WaitingDialog.showDialog(Ui.gui(), "Connecting", "Connecting to " + spec.displayName() + " ...");
        Ui.async(() -> { s.connect(); return null; }, x -> {
            wait.close();
            s.setOnStateChanged(this::updateStatus);
            s.setOnConnectionLost(() -> connectionLost(s));
            s.start();
            sessions.add(s);
            show(s);
        }, err -> {
            wait.close();
            s.close();
            Ui.error("Connection Failed: " + spec.displayName(), err);
        });
    }

    private void show(Session s) {
        current = s;
        holder.removeAllComponents();
        holder.addComponent(s.root(), BorderLayout.Location.CENTER);
        setFocusedInteractable(s.contentFocus());
        updateStatus();
    }

    private void connectionLost(Session s) {
        if (Ui.confirm("Connection Lost", "The connection to " + s.spec().displayName()
                + " was lost.\n\nReconnect?")) {
            s.reconnect(this::updateStatus);
        }
    }

    private void switchConnection() {
        if (sessions.isEmpty()) {
            Ui.message("Switch Connection", "There are no open connections.");
            return;
        }
        ActionListDialogBuilder b = new ActionListDialogBuilder().setTitle("Connections").setCanCancel(true);
        for (Session s : sessions) {
            b.addAction((s == current ? "* " : "  ") + s.spec().displayName() + "  [" + s.state() + "]", () -> show(s));
        }
        b.build().showDialog(Ui.gui());
    }

    private void reconnect() {
        if (current == null) return;
        if (current.state() == Session.State.CONNECTED) {
            current.pollNow();
            return;
        }
        current.reconnect(this::updateStatus);
    }

    private void disconnect() {
        if (current != null) current.disconnect();
    }

    private void closeCurrent() {
        if (current == null) return;
        Session s = current;
        s.close();
        sessions.remove(s);
        current = null;
        if (sessions.isEmpty()) showWelcome();
        else show(sessions.get(sessions.size() - 1));
        updateStatus();
    }

    public void exit() {
        for (Session s : sessions) s.close();
        sessions.clear();
        close();
    }

    private void updateStatus() {
        String keys = "F1-F6 tabs  F10 menu  Esc tabbar  Ctrl+N new  Ctrl+O switch  Ctrl+Q quit";
        String text;
        // not a line glyph: the window frame below would join with it
        String sep = Glyphs.extended() ? " " + Glyphs.guideDot() + " " : " | ";
        if (current == null) {
            text = " Not connected" + sep + keys;
        } else {
            text = " " + current.spec().displayName() + sep + current.state()
                    + sep + "every " + (intervalMs / 1000.0) + "s" + sep + sessions.size() + " conn" + sep + keys;
        }
        int w = Ui.gui() == null ? 200 : Ui.screenSize().getColumns() - 2;
        status.setText(Fmt.pad(Fmt.trunc(text, w), w));
        setTitle(current == null ? TITLE : TITLE + " - " + current.spec().displayName());
    }

    // ------------------------------------------------------------------ misc dialogs

    private void changeInterval() {
        String in = TextInputDialog.showDialog(Ui.gui(), "Update Interval",
                "Polling interval in seconds:", String.valueOf(intervalMs / 1000.0));
        if (in == null) return;
        try {
            double secs = Double.parseDouble(in.trim());
            if (secs < 0.25) throw new NumberFormatException();
            intervalMs = (long) (secs * 1000);
            for (Session s : sessions) s.monitor().setInterval(intervalMs);
            updateStatus();
        } catch (NumberFormatException e) {
            Ui.message("Update Interval", "Enter a number of seconds >= 0.25");
        }
    }

    private void exportCsv() {
        if (current == null) {
            Ui.message("Save chart data", "Not connected.");
            return;
        }
        String def = Path.of(System.getProperty("user.dir"), "textconsole-" + current.spec().target().replaceAll("[^A-Za-z0-9.-]", "_")
                + "-" + System.currentTimeMillis() / 1000 + ".csv").toString();
        String file = TextInputDialog.showDialog(Ui.gui(), "Save chart data as CSV", "File name:", def);
        if (file == null || file.isBlank()) return;
        List<TimeSeries> all = current.monitor().allSeries();
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(Path.of(file.trim()), StandardCharsets.UTF_8))) {
            StringBuilder h = new StringBuilder("Time");
            for (TimeSeries ts : all) h.append(",\"").append(ts.name().replace("\"", "'")).append('"');
            out.println(h);
            long[] times = current.monitor().heap.used().times();
            for (long t : times) {
                StringBuilder row = new StringBuilder(Fmt.dateTime(t));
                for (TimeSeries ts : all) {
                    double v = ts.valueAt(t);
                    row.append(',');
                    if (!Double.isNaN(v) && ts.lastTime() >= t && ts.firstTime() <= t) {
                        row.append(v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.3f", v));
                    }
                }
                out.println(row);
            }
            Ui.message("Save chart data", "Saved " + times.length + " samples x " + all.size() + " series to\n" + file.trim());
        } catch (IOException e) {
            Ui.error("Save chart data", e);
        }
    }

    private void showKeys() {
        Ui.showText("Keyboard shortcuts", String.join("\n",
                "Global",
                "  F1..F6 / Alt+1..6   Overview, Memory, Threads, Classes, VM Summary, MBeans",
                "  F10                 Open the menu bar",
                "  Esc                 Focus the tab bar (then Left/Right to switch tabs)",
                "  Tab / Shift+Tab     Move focus between controls (arrows work too)",
                "  Ctrl+N              New connection",
                "  Ctrl+O              Switch between open connections",
                "  Ctrl+R              Reconnect (or refresh if connected)",
                "  Ctrl+U              Refresh now",
                "  Ctrl+W              Close the current connection",
                "  Ctrl+Q              Quit",
                "",
                "Combo boxes          Enter opens the list, arrows select, Enter confirms",
                "Tables               Up/Down/PgUp/PgDn move, Enter activates the row",
                "",
                "Threads tab          Arrow through threads to see their stack traces;",
                "                     'Detect Deadlock' and 'Thread Dump' buttons",
                "MBeans tab           Tree: Enter/Right expands, Left collapses / goes to parent.",
                "                     Attributes: Enter to view, set (writable) or plot (numeric).",
                "                     Operations: Enter to fill in parameters and invoke.",
                "                     Notifications: Subscribe / Unsubscribe / Clear.",
                "",
                "Charts: '#' filled area (used), '-' committed / peak, '=' max, '*' counts"));
    }

    private void about() {
        Ui.message("About TextConsole", "TextConsole\nA JConsole-compatible monitoring and management console\n"
                + "rendered in ASCII with Lanterna.\n\nRunning on Java " + System.getProperty("java.version")
                + " (" + System.getProperty("java.vm.name") + ")");
    }
}
