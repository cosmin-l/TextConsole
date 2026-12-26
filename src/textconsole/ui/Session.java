package textconsole.ui;

import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Interactable;
import com.googlecode.lanterna.gui2.Panel;
import textconsole.jmx.ConnectionSpec;
import textconsole.jmx.Snapshot;
import textconsole.jmx.VMConnection;
import textconsole.jmx.VMMonitor;
import textconsole.ui.tabs.ClassesTab;
import textconsole.ui.tabs.MBeansTab;
import textconsole.ui.tabs.MemoryTab;
import textconsole.ui.tabs.OverviewTab;
import textconsole.ui.tabs.Tab;
import textconsole.ui.tabs.ThreadsTab;
import textconsole.ui.tabs.VMSummaryTab;

import java.util.ArrayList;
import java.util.List;

/** One monitored VM: its connection, poller and the six tabs (one JConsole internal frame). */
public final class Session {

    public enum State { CONNECTING, CONNECTED, DISCONNECTED }

    private final VMConnection conn;
    private final VMMonitor monitor;
    private final List<Tab> tabs = new ArrayList<>();
    private TabBar tabBar;
    private final Panel root = new Panel(new BorderLayout());
    private final Panel content = new Panel(new BorderLayout());
    private int current;
    private volatile State state = State.CONNECTING;
    private VMSummaryTab summaryTab;
    private MBeansTab mbeansTab;
    private Runnable onStateChanged = () -> { };
    private Runnable onConnectionLost = () -> { };
    private boolean lostReported;

    public Session(ConnectionSpec spec, long intervalMs) {
        this.conn = new VMConnection(spec);
        this.monitor = new VMMonitor(conn, intervalMs);
    }

    public ConnectionSpec spec() {
        return conn.spec();
    }

    public VMMonitor monitor() {
        return monitor;
    }

    public State state() {
        return state;
    }

    public Panel root() {
        return root;
    }

    public TabBar tabBar() {
        return tabBar;
    }

    public void setOnStateChanged(Runnable r) {
        this.onStateChanged = r;
    }

    public void setOnConnectionLost(Runnable r) {
        this.onConnectionLost = r;
    }

    /** Blocking; call from a background thread. */
    public void connect() throws Exception {
        conn.connect();
    }

    /** Builds the tabs and starts polling. GUI thread, after a successful {@link #connect()}. */
    public void start() {
        summaryTab = new VMSummaryTab(monitor);
        mbeansTab = new MBeansTab(monitor);
        tabs.add(new OverviewTab(monitor));
        tabs.add(new MemoryTab(monitor));
        tabs.add(new ThreadsTab(monitor));
        tabs.add(new ClassesTab(monitor));
        tabs.add(summaryTab);
        tabs.add(mbeansTab);
        List<String> titles = new ArrayList<>();
        for (Tab t : tabs) titles.add(t.title());
        tabBar = new TabBar(titles);
        tabBar.setOnChange(this::showTab);
        root.addComponent(tabBar, BorderLayout.Location.TOP);
        root.addComponent(content, BorderLayout.Location.CENTER);
        showTab(0);

        monitor.addListener(s -> Ui.later(() -> onSnapshot(s)));
        monitor.addFailureListener(t -> Ui.later(this::lost));
        conn.setOnConnectionLost(() -> Ui.later(this::lost));
        setState(State.CONNECTED);
        monitor.start();
    }

    private void setState(State s) {
        state = s;
        onStateChanged.run();
    }

    private void lost() {
        if (state != State.CONNECTED) return;
        monitor.stop();
        setState(State.DISCONNECTED);
        if (!lostReported) {
            lostReported = true;
            onConnectionLost.run();
        }
    }

    private void onSnapshot(Snapshot s) {
        if (state != State.CONNECTED) return;
        if (current >= 0 && current < tabs.size()) tabs.get(current).update(s);
    }

    private void showTab(int index) {
        current = index;
        content.removeAllComponents();
        Tab t = tabs.get(index);
        content.addComponent(t.component(), BorderLayout.Location.CENTER);
        if (tabBar.getSelected() != index) tabBar.select(index);
        if (state == State.CONNECTED || monitor.last() != null) t.activated(monitor.last());
    }

    public void selectTab(int index) {
        if (tabBar != null) tabBar.select(index);
    }

    public int tabCount() {
        return tabs.size();
    }

    /** Focus target inside the current tab. */
    public Interactable contentFocus() {
        Interactable i = tabs.get(current).defaultFocus();
        return i != null ? i : tabBar;
    }

    public void pollNow() {
        if (state == State.CONNECTED) monitor.pollNow();
    }

    public void disconnect() {
        monitor.stop();
        conn.close();
        setState(State.DISCONNECTED);
    }

    /** Reconnects in the background, keeping the collected chart history. */
    public void reconnect(Runnable done) {
        monitor.stop();
        setState(State.CONNECTING);
        Ui.async(() -> { conn.connect(); return null; }, x -> {
            lostReported = false;
            summaryTab.invalidateStatic();
            mbeansTab.reconnected();
            setState(State.CONNECTED);
            monitor.start();
            done.run();
        }, err -> {
            setState(State.DISCONNECTED);
            Ui.error("Reconnect failed", err);
        });
    }

    public void close() {
        for (Tab t : tabs) {
            try { t.dispose(); } catch (Exception ignored) { }
        }
        monitor.shutdown();
        conn.close();
    }
}
