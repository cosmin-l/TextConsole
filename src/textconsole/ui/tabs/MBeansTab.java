package textconsole.ui.tabs;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.gui2.BasicWindow;
import com.googlecode.lanterna.gui2.BorderLayout;
import com.googlecode.lanterna.gui2.Button;
import com.googlecode.lanterna.gui2.Component;
import com.googlecode.lanterna.gui2.GridLayout;
import com.googlecode.lanterna.gui2.Interactable;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.TextBox;
import com.googlecode.lanterna.gui2.Window;
import com.googlecode.lanterna.gui2.dialogs.ActionListDialogBuilder;
import com.googlecode.lanterna.gui2.dialogs.TextInputDialog;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import textconsole.jmx.Snapshot;
import textconsole.jmx.VMMonitor;
import textconsole.ui.AttributePlotWindow;
import textconsole.ui.SelectTable;
import textconsole.ui.TabBar;
import textconsole.ui.Ui;
import textconsole.util.Fmt;
import textconsole.util.Values;

import javax.management.Attribute;
import javax.management.AttributeList;
import javax.management.Descriptor;
import javax.management.MBeanAttributeInfo;
import javax.management.MBeanConstructorInfo;
import javax.management.MBeanInfo;
import javax.management.MBeanNotificationInfo;
import javax.management.MBeanOperationInfo;
import javax.management.MBeanParameterInfo;
import javax.management.MBeanServerConnection;
import javax.management.MBeanServerDelegate;
import javax.management.MBeanServerNotification;
import javax.management.Notification;
import javax.management.NotificationListener;
import javax.management.ObjectName;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MBeans: tree of all registered MBeans; for the selected MBean the attributes (view, edit,
 * plot), operations (invoke), notifications (subscribe) and metadata.
 */
public class MBeansTab implements Tab {

    // ------------------------------------------------------------------ tree model
    private static final class Node {
        final String label;
        final String key;
        final int depth;
        ObjectName name;
        final TreeMap<String, Node> children = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        Node(String label, String key, int depth) {
            this.label = label;
            this.key = key;
            this.depth = depth;
        }

        Node child(String label) {
            return children.computeIfAbsent(label, l -> new Node(l, key + "\u0000" + l, depth + 1));
        }
    }

    private static final class Subscription {
        final NotificationListener listener;
        final List<Notification> received = new ArrayList<>();

        Subscription(NotificationListener l) {
            this.listener = l;
        }
    }

    private record AttrRow(MBeanAttributeInfo info, Object value, String error) {}

    private static final String[] VIEWS = {"Attributes", "Operations", "Notifications", "Metadata"};

    private final VMMonitor monitor;
    private final Panel root = new Panel(Ui.grid(2));
    private final SelectTable<String> tree;
    private final Set<String> expanded = new HashSet<>();
    private List<Node> visible = List.of();
    private Node treeRoot = new Node("", "", -1);
    private boolean treeLoaded;
    private boolean treeLoading;
    private volatile boolean treeDirty;
    private NotificationListener delegateListener;

    private final Label header = new Label("Select an MBean in the tree (Enter / arrows).");
    private final TabBar viewBar = new TabBar(List.of(VIEWS), false);
    private final Panel viewHolder = new Panel(new BorderLayout());

    private final SelectTable<String> attrTable = new SelectTable<>("Name", "Value");
    private final Panel attrPanel = new Panel(new BorderLayout());
    private List<AttrRow> attrRows = List.of();

    private final SelectTable<String> opTable = new SelectTable<>("Operation", "Returns", "Impact");
    private final Panel opPanel = new Panel(new BorderLayout());
    private List<MBeanOperationInfo> ops = List.of();

    private final SelectTable<String> notifTable = new SelectTable<>("TimeStamp", "Type", "UserData", "SeqNum", "Message", "Source");
    private final Panel notifPanel = new Panel(new BorderLayout());
    private final Label notifStatus = new Label("");

    private final TextBox metaText = Ui.readOnlyText(new TerminalSize(40, 5));
    private final Panel metaPanel = new Panel(new BorderLayout());

    private final Map<ObjectName, Subscription> subscriptions = new ConcurrentHashMap<>();
    private ObjectName current;
    private MBeanInfo currentInfo;

    public MBeansTab(VMMonitor m) {
        this.monitor = m;
        tree = new SelectTable<>("MBeans") {
            @Override
            public Result handleKeyStroke(KeyStroke k) {
                Node n = selectedNode();
                if (n != null && k.getKeyType() == KeyType.ArrowRight && !n.children.isEmpty()) {
                    if (expanded.add(n.key)) rebuildRows();
                    return Result.HANDLED;
                }
                if (n != null && k.getKeyType() == KeyType.ArrowLeft) {
                    if (!n.children.isEmpty() && expanded.remove(n.key)) {
                        rebuildRows();
                        return Result.HANDLED;
                    }
                    selectParent(n);
                    return Result.HANDLED;
                }
                return super.handleKeyStroke(k);
            }
        };
        tree.setSelectAction(this::treeEnter);
        tree.setOnSelectionChanged(() -> {
            Node n = selectedNode();
            if (n != null && n.name != null && !n.name.equals(current)) showMBean(n.name);
        });

        TerminalSize ss = Ui.screenSize();
        tree.setPreferredSize(new TerminalSize(Math.max(28, ss.getColumns() / 3), 10));

        Panel left = new Panel(new BorderLayout());
        left.addComponent(tree, BorderLayout.Location.CENTER);
        left.addComponent(Ui.hbox(new Button("Refresh", this::loadTree)), BorderLayout.Location.BOTTOM);
        root.addComponent(Ui.titled("MBean Tree  (Enter/Right=expand, Left=collapse)", left),
                GridLayout.createLayoutData(GridLayout.Alignment.FILL, GridLayout.Alignment.FILL, false, true));

        Panel right = new Panel(new BorderLayout());
        right.addComponent(Ui.vbox(header, viewBar), BorderLayout.Location.TOP);
        right.addComponent(viewHolder, BorderLayout.Location.CENTER);
        root.addComponent(Ui.titled("MBean", right), Ui.fillGrid());

        // attributes view
        attrTable.setSelectAction(this::attributeAction);
        attrPanel.addComponent(attrTable, BorderLayout.Location.CENTER);
        attrPanel.addComponent(Ui.hbox(new Button("Refresh", this::loadAttributes),
                new Label("Enter on an attribute: view / edit / plot")), BorderLayout.Location.BOTTOM);
        // operations view
        opTable.setSelectAction(this::invokeSelectedOperation);
        opPanel.addComponent(opTable, BorderLayout.Location.CENTER);
        opPanel.addComponent(new Label("Enter on an operation to invoke it."), BorderLayout.Location.BOTTOM);
        // notifications view
        notifTable.setSelectAction(this::showSelectedNotification);
        notifPanel.addComponent(Ui.hbox(new Button("Subscribe", this::subscribe),
                new Button("Unsubscribe", this::unsubscribe), new Button("Clear", this::clearNotifications),
                notifStatus), BorderLayout.Location.TOP);
        notifPanel.addComponent(notifTable, BorderLayout.Location.CENTER);
        // metadata view
        metaPanel.addComponent(metaText, BorderLayout.Location.CENTER);

        viewBar.setOnChange(i -> showView());
        showView();
    }

    @Override
    public String title() {
        return "MBeans";
    }

    @Override
    public Component component() {
        return root;
    }

    @Override
    public Interactable defaultFocus() {
        return tree;
    }

    @Override
    public void activated(Snapshot last) {
        if (!treeLoaded || treeDirty) loadTree();
    }

    @Override
    public void update(Snapshot s) {
        if (treeDirty) loadTree();
    }

    /** Called after a reconnect: listeners registered on the old connection are gone. */
    public void reconnected() {
        subscriptions.clear();
        delegateListener = null;
        treeLoaded = false;
        loadTree();
        if (current != null) showMBean(current);
    }

    @Override
    public void dispose() {
        MBeanServerConnection mbsc = monitor.connection().mbsc();
        for (var e : subscriptions.entrySet()) {
            try { mbsc.removeNotificationListener(e.getKey(), e.getValue().listener); } catch (Exception ignored) { }
        }
        subscriptions.clear();
        if (delegateListener != null) {
            try { mbsc.removeNotificationListener(MBeanServerDelegate.DELEGATE_NAME, delegateListener); } catch (Exception ignored) { }
        }
    }

    private MBeanServerConnection mbsc() {
        return monitor.connection().mbsc();
    }

    // ------------------------------------------------------------------ tree

    private void loadTree() {
        if (treeLoading) return;
        treeLoading = true;
        treeDirty = false;
        Ui.async(() -> {
            MBeanServerConnection c = mbsc();
            if (delegateListener == null) {
                NotificationListener l = (n, hb) -> {
                    if (n instanceof MBeanServerNotification) treeDirty = true;
                };
                c.addNotificationListener(MBeanServerDelegate.DELEGATE_NAME, l, null, null);
                delegateListener = l;
            }
            return c.queryNames(null, null);
        }, names -> {
            treeLoading = false;
            treeLoaded = true;
            Node r = new Node("", "", -1);
            for (ObjectName on : names) {
                Node n = r.child(on.getDomain());
                for (String[] kv : keyProperties(on)) n = n.child(kv[1]);
                n.name = on;
            }
            boolean first = treeRoot.children.isEmpty();
            treeRoot = r;
            if (first && r.children.containsKey("java.lang")) expanded.add(r.children.get("java.lang").key);
            rebuildRows();
        }, err -> {
            treeLoading = false;
            Ui.error("MBeans", err);
        });
    }

    /** Splits the key property list in its original order, honoring quoted values. */
    static List<String[]> keyProperties(ObjectName on) {
        String s = on.getKeyPropertyListString();
        List<String[]> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted && c == '\\' && i + 1 < s.length()) {
                cur.append(c).append(s.charAt(++i));
                continue;
            }
            if (c == '"') quoted = !quoted;
            if (c == ',' && !quoted) {
                out.add(splitKv(cur.toString()));
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (!cur.isEmpty()) out.add(splitKv(cur.toString()));
        // like JConsole (com.sun.tools.jconsole.mbeans.keyPropertyList=type,j2eeType): these keys come first
        List<String[]> ordered = new ArrayList<>();
        for (String first : new String[]{"type", "j2eeType"}) {
            for (String[] kv : out) if (kv[0].equals(first)) ordered.add(kv);
        }
        for (String[] kv : out) if (!ordered.contains(kv)) ordered.add(kv);
        return ordered;
    }

    private static String[] splitKv(String p) {
        int eq = p.indexOf('=');
        return eq < 0 ? new String[]{p, p} : new String[]{p.substring(0, eq), p.substring(eq + 1)};
    }

    private void rebuildRows() {
        Node selected = selectedNode();
        List<Node> out = new ArrayList<>();
        flatten(treeRoot, out);
        visible = out;
        List<List<String>> rows = new ArrayList<>();
        for (Node n : out) {
            String marker = n.children.isEmpty() ? "  " : expanded.contains(n.key) ? "- " : "+ ";
            String suffix = "";
            if (n.name != null) {
                Subscription sub = subscriptions.get(n.name);
                if (sub != null) {
                    synchronized (sub.received) {
                        suffix = "  [" + sub.received.size() + " notif]";
                    }
                }
            }
            rows.add(List.of("  ".repeat(n.depth) + marker + (n.name != null && n.children.isEmpty() ? "* " : "") + n.label + suffix));
        }
        int target = -1;
        if (selected != null) {
            for (int i = 0; i < out.size(); i++) if (out.get(i).key.equals(selected.key)) { target = i; break; }
        }
        tree.setRows(rows);
        if (target >= 0 && target != tree.getSelectedRow()) tree.setSelectedRow(target);
    }

    private void flatten(Node n, List<Node> out) {
        for (Node c : n.children.values()) {
            out.add(c);
            if (expanded.contains(c.key)) flatten(c, out);
        }
    }

    private Node selectedNode() {
        int i = tree.getSelectedRow();
        return i >= 0 && i < visible.size() ? visible.get(i) : null;
    }

    private void selectParent(Node n) {
        int idx = visible.indexOf(n);
        for (int i = idx - 1; i >= 0; i--) {
            if (visible.get(i).depth < n.depth) {
                tree.setSelectedRow(i);
                return;
            }
        }
    }

    private void treeEnter() {
        Node n = selectedNode();
        if (n == null) return;
        if (!n.children.isEmpty()) {
            if (!expanded.remove(n.key)) expanded.add(n.key);
            rebuildRows();
        }
        if (n.name != null) showMBean(n.name);
    }

    // ------------------------------------------------------------------ MBean views

    private void showView() {
        viewHolder.removeAllComponents();
        Panel p = switch (viewBar.getSelected()) {
            case 1 -> opPanel;
            case 2 -> notifPanel;
            case 3 -> metaPanel;
            default -> attrPanel;
        };
        viewHolder.addComponent(p, BorderLayout.Location.CENTER);
        if (viewBar.getSelected() == 2) refreshNotifications();
    }

    private void showMBean(ObjectName name) {
        current = name;
        header.setText(Fmt.trunc(name.toString(), 200));
        ObjectName requested = name;
        Ui.async(() -> mbsc().getMBeanInfo(requested), info -> {
            if (!requested.equals(current)) return;
            currentInfo = info;
            fillOperations(info);
            fillMetadata(requested, info);
            refreshNotifications();
            loadAttributes();
        }, err -> {
            if (!requested.equals(current)) return;
            currentInfo = null;
            attrTable.setRows(List.of());
            opTable.setRows(List.of());
            metaText.setText("Unable to get MBean info: " + Fmt.error(err));
        });
    }

    private void loadAttributes() {
        ObjectName name = current;
        MBeanInfo info = currentInfo;
        if (name == null || info == null) return;
        Ui.async(() -> {
            MBeanAttributeInfo[] ais = info.getAttributes();
            List<String> readable = new ArrayList<>();
            for (MBeanAttributeInfo a : ais) if (a.isReadable()) readable.add(a.getName());
            Map<String, Object> values = new LinkedHashMap<>();
            try {
                AttributeList al = mbsc().getAttributes(name, readable.toArray(new String[0]));
                for (Attribute a : al.asList()) values.put(a.getName(), a.getValue());
            } catch (java.io.IOException e) {
                throw e;
            } catch (Exception ignored) {
                // fall back to reading attributes one by one below
            }
            List<AttrRow> rows = new ArrayList<>();
            for (MBeanAttributeInfo a : ais) {
                if (!a.isReadable()) {
                    rows.add(new AttrRow(a, null, "(write-only)"));
                } else if (values.containsKey(a.getName())) {
                    rows.add(new AttrRow(a, values.get(a.getName()), null));
                } else {
                    // getAttributes silently drops failing attributes: fetch individually to get the reason
                    try {
                        rows.add(new AttrRow(a, mbsc().getAttribute(name, a.getName()), null));
                    } catch (java.io.IOException e) {
                        throw e; // connection problem
                    } catch (Exception e) {
                        rows.add(new AttrRow(a, null, "Unavailable (" + Fmt.error(e).replace('\n', ' ') + ")"));
                    }
                }
            }
            return rows;
        }, rows -> {
            if (!name.equals(current)) return;
            attrRows = rows;
            List<List<String>> data = new ArrayList<>();
            for (AttrRow r : rows) {
                String v = r.error() != null ? r.error() : Values.summary(r.value());
                data.add(List.of(r.info().getName() + (r.info().isWritable() ? " (rw)" : ""), Fmt.trunc(v, 120)));
            }
            attrTable.setRows(data);
        });
    }

    private AttrRow selectedAttribute() {
        int i = attrTable.getSelectedRow();
        return i >= 0 && i < attrRows.size() ? attrRows.get(i) : null;
    }

    private void attributeAction() {
        AttrRow r = selectedAttribute();
        ObjectName name = current;
        if (r == null || name == null) return;
        MBeanAttributeInfo a = r.info();
        ActionListDialogBuilder b = new ActionListDialogBuilder()
                .setTitle(a.getName())
                .setDescription(Values.prettyType(a.getType()) + (a.isWritable() ? ", read/write" : ", read-only")
                        + (a.getDescription() != null && !a.getDescription().equals(a.getName()) ? "\n" + Fmt.trunc(a.getDescription(), 70) : ""))
                .setCanCancel(true);
        b.addAction("View value", () -> Ui.showText(a.getName(), r.error() != null ? r.error() : Values.full(r.value())));
        if (a.isWritable() && Values.isEditable(a.getType())) {
            b.addAction("Set value...", () -> editAttribute(name, r));
        }
        if (r.value() instanceof Number) {
            b.addAction("Plot over time", () -> AttributePlotWindow.show(mbsc(), name, a.getName(), monitor.intervalMs()));
        }
        b.addAction("Refresh", this::loadAttributes);
        b.build().showDialog(Ui.gui());
    }

    private void editAttribute(ObjectName name, AttrRow r) {
        MBeanAttributeInfo a = r.info();
        String initial = r.value() == null ? "" : r.value().getClass().isArray()
                ? Values.summary(r.value()).replaceAll("^\\[|]$", "") : String.valueOf(r.value());
        String in = TextInputDialog.showDialog(Ui.gui(), "Set " + a.getName(),
                "New value (" + Values.prettyType(a.getType()) + "):", initial);
        if (in == null) return;
        Object v;
        try {
            v = Values.parse(in, a.getType());
        } catch (IllegalArgumentException e) {
            Ui.message("Invalid value", e.getMessage());
            return;
        }
        Ui.async(() -> { mbsc().setAttribute(name, new Attribute(a.getName(), v)); return null; },
                x -> loadAttributes(), err -> Ui.error("Set attribute failed", err));
    }

    // ------------------------------------------------------------------ operations

    private void fillOperations(MBeanInfo info) {
        ops = new ArrayList<>(List.of(info.getOperations()));
        ops.sort((x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        List<List<String>> rows = new ArrayList<>();
        for (MBeanOperationInfo o : ops) {
            rows.add(List.of(signature(o), Values.prettyType(o.getReturnType()), impact(o.getImpact())));
        }
        opTable.setRows(rows);
    }

    private static String signature(MBeanOperationInfo o) {
        StringBuilder sb = new StringBuilder(o.getName()).append('(');
        MBeanParameterInfo[] ps = o.getSignature();
        for (int i = 0; i < ps.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(Values.prettyType(ps[i].getType())).append(' ').append(ps[i].getName());
        }
        return sb.append(')').toString();
    }

    private static String impact(int impact) {
        return switch (impact) {
            case MBeanOperationInfo.INFO -> "INFO";
            case MBeanOperationInfo.ACTION -> "ACTION";
            case MBeanOperationInfo.ACTION_INFO -> "ACTION_INFO";
            default -> "UNKNOWN";
        };
    }

    private void invokeSelectedOperation() {
        int i = opTable.getSelectedRow();
        if (i < 0 || i >= ops.size() || current == null) return;
        MBeanOperationInfo op = ops.get(i);
        ObjectName name = current;
        MBeanParameterInfo[] ps = op.getSignature();

        BasicWindow win = new BasicWindow("Invoke " + op.getName());
        win.setHints(List.of(Window.Hint.MODAL, Window.Hint.CENTERED));
        Panel p = new Panel(Ui.grid(2));
        if (op.getDescription() != null && !op.getDescription().equals(op.getName())) {
            p.addComponent(new Label(Ui.wrap(op.getDescription(), 70)), Ui.hfillGrid(2));
        }
        p.addComponent(new Label("Returns " + Values.prettyType(op.getReturnType()) + ", impact " + impact(op.getImpact())), Ui.hfillGrid(2));
        List<TextBox> inputs = new ArrayList<>();
        for (MBeanParameterInfo pi : ps) {
            p.addComponent(new Label(Values.prettyType(pi.getType()) + " " + pi.getName() + ":"));
            TextBox tb = new TextBox(new TerminalSize(40, 1));
            if (!Values.isEditable(pi.getType())) {
                tb.setText("null");
            } else if (pi.getType().equals("boolean")) {
                tb.setText("false");
            } else if (Values.isPrimitive(pi.getType())) {
                tb.setText("0");
            }
            inputs.add(tb);
            p.addComponent(tb);
        }
        if (ps.length == 0) p.addComponent(new Label("(no parameters)"), Ui.hfillGrid(2));
        boolean[] go = {false};
        p.addComponent(Ui.space(), Ui.hfillGrid(2));
        p.addComponent(Ui.hbox(new Button("Invoke", () -> { go[0] = true; win.close(); }),
                new Button("Cancel", win::close)), Ui.hfillGrid(2));
        win.setComponent(p);
        Ui.closeOnEscape(win);
        Ui.gui().addWindowAndWait(win);
        if (!go[0]) return;

        Object[] args = new Object[ps.length];
        String[] sig = new String[ps.length];
        for (int k = 0; k < ps.length; k++) {
            sig[k] = ps[k].getType();
            String text = inputs.get(k).getText();
            if (!Values.isEditable(sig[k])) {
                if (!text.trim().equals("null") && !text.isBlank()) {
                    Ui.message("Invoke", "Parameter '" + ps[k].getName() + "' of type " + sig[k]
                            + " cannot be entered as text; only null is supported.");
                    return;
                }
                args[k] = null;
                continue;
            }
            try {
                args[k] = Values.parse(text, sig[k]);
            } catch (IllegalArgumentException e) {
                Ui.message("Invalid parameter", e.getMessage());
                return;
            }
        }
        Ui.async(() -> mbsc().invoke(name, op.getName(), args, sig), result -> {
            if ("void".equals(op.getReturnType()) || "java.lang.Void".equals(op.getReturnType())) {
                Ui.message("Operation return value", "Method successfully invoked");
            } else {
                Ui.showText(op.getName() + " returned", Values.full(result));
            }
            loadAttributes();
        }, err -> Ui.error("Problem invoking " + op.getName(), err));
    }

    // ------------------------------------------------------------------ notifications

    private void subscribe() {
        ObjectName name = current;
        MBeanInfo info = currentInfo;
        if (name == null) return;
        if (subscriptions.containsKey(name)) return;
        boolean broadcaster = info != null && info.getNotifications().length > 0;
        Ui.async(() -> {
            if (!broadcaster && !mbsc().isInstanceOf(name, "javax.management.NotificationBroadcaster")) {
                throw new IllegalStateException(name + " does not emit notifications");
            }
            Subscription[] holder = new Subscription[1];
            NotificationListener l = (n, hb) -> {
                synchronized (holder[0].received) {
                    holder[0].received.add(n);
                }
                Ui.later(() -> {
                    if (name.equals(current)) refreshNotifications();
                    rebuildRows();
                });
            };
            holder[0] = new Subscription(l);
            mbsc().addNotificationListener(name, l, null, null);
            return holder[0];
        }, sub -> {
            subscriptions.put(name, sub);
            refreshNotifications();
            rebuildRows();
        });
    }

    private void unsubscribe() {
        ObjectName name = current;
        Subscription sub = name == null ? null : subscriptions.remove(name);
        if (sub == null) return;
        Ui.async(() -> { mbsc().removeNotificationListener(name, sub.listener); return null; },
                x -> { refreshNotifications(); rebuildRows(); },
                err -> { refreshNotifications(); rebuildRows(); });
    }

    private void clearNotifications() {
        Subscription sub = current == null ? null : subscriptions.get(current);
        if (sub != null) {
            synchronized (sub.received) {
                sub.received.clear();
            }
        }
        refreshNotifications();
        rebuildRows();
    }

    private List<Notification> currentNotifications() {
        Subscription sub = current == null ? null : subscriptions.get(current);
        if (sub == null) return List.of();
        synchronized (sub.received) {
            List<Notification> copy = new ArrayList<>(sub.received);
            java.util.Collections.reverse(copy); // newest first
            return copy;
        }
    }

    private void refreshNotifications() {
        boolean subscribed = current != null && subscriptions.containsKey(current);
        List<Notification> list = currentNotifications();
        notifStatus.setText(current == null ? "" : (subscribed ? "Subscribed" : "Not subscribed")
                + ", " + list.size() + " notifications");
        List<List<String>> rows = new ArrayList<>();
        for (Notification n : list) {
            rows.add(List.of(Fmt.dateTime(n.getTimeStamp()), n.getType(), Fmt.trunc(Values.summary(n.getUserData()), 40),
                    String.valueOf(n.getSequenceNumber()), Fmt.trunc(String.valueOf(n.getMessage()), 60),
                    String.valueOf(n.getSource())));
        }
        notifTable.setRows(rows);
    }

    private void showSelectedNotification() {
        List<Notification> list = currentNotifications();
        int i = notifTable.getSelectedRow();
        if (i < 0 || i >= list.size()) return;
        Notification n = list.get(i);
        String text = "TimeStamp: " + Fmt.dateTime(n.getTimeStamp()) + "\n"
                + "Type:      " + n.getType() + "\n"
                + "SeqNum:    " + n.getSequenceNumber() + "\n"
                + "Source:    " + n.getSource() + "\n"
                + "Class:     " + n.getClass().getName() + "\n"
                + "Message:   " + n.getMessage() + "\n\n"
                + "UserData:\n" + Values.full(n.getUserData());
        Ui.showText("Notification", text);
    }

    // ------------------------------------------------------------------ metadata

    private void fillMetadata(ObjectName name, MBeanInfo info) {
        StringBuilder sb = new StringBuilder();
        sb.append("MBeanInfo\n").append(textconsole.ui.Glyphs.rule(60)).append('\n');
        sb.append("ObjectName:   ").append(name).append('\n');
        sb.append("ClassName:    ").append(info.getClassName()).append('\n');
        sb.append("Description:  ").append(info.getDescription()).append('\n');
        descriptor(sb, info.getDescriptor(), "  ");

        sb.append("\nAttributes (").append(info.getAttributes().length).append(")\n").append(textconsole.ui.Glyphs.rule(60)).append('\n');
        for (MBeanAttributeInfo a : info.getAttributes()) {
            sb.append("  ").append(a.getName()).append(" : ").append(Values.prettyType(a.getType()))
                    .append("  [").append(a.isReadable() ? "R" : "").append(a.isWritable() ? "W" : "")
                    .append(a.isIs() ? ", is" : "").append("]\n");
            if (a.getDescription() != null && !a.getDescription().equals(a.getName())) {
                sb.append("      ").append(a.getDescription()).append('\n');
            }
            descriptor(sb, a.getDescriptor(), "      ");
        }
        sb.append("\nOperations (").append(info.getOperations().length).append(")\n").append(textconsole.ui.Glyphs.rule(60)).append('\n');
        for (MBeanOperationInfo o : info.getOperations()) {
            sb.append("  ").append(Values.prettyType(o.getReturnType())).append(' ').append(signature(o))
                    .append("  impact=").append(impact(o.getImpact())).append('\n');
            if (o.getDescription() != null && !o.getDescription().equals(o.getName())) {
                sb.append("      ").append(o.getDescription()).append('\n');
            }
            for (MBeanParameterInfo p : o.getSignature()) {
                if (p.getDescription() != null && !p.getDescription().equals(p.getName())) {
                    sb.append("      ").append(p.getName()).append(": ").append(p.getDescription()).append('\n');
                }
            }
        }
        sb.append("\nNotifications (").append(info.getNotifications().length).append(")\n").append(textconsole.ui.Glyphs.rule(60)).append('\n');
        for (MBeanNotificationInfo n : info.getNotifications()) {
            sb.append("  ").append(n.getName()).append('\n');
            sb.append("      types: ").append(String.join(", ", n.getNotifTypes())).append('\n');
            if (n.getDescription() != null) sb.append("      ").append(n.getDescription()).append('\n');
        }
        sb.append("\nConstructors (").append(info.getConstructors().length).append(")\n").append(textconsole.ui.Glyphs.rule(60)).append('\n');
        for (MBeanConstructorInfo c : info.getConstructors()) {
            sb.append("  ").append(c.getName()).append('(');
            MBeanParameterInfo[] ps = c.getSignature();
            for (int i = 0; i < ps.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(Values.prettyType(ps[i].getType())).append(' ').append(ps[i].getName());
            }
            sb.append(")\n");
        }
        metaText.setText(sb.toString());
        metaText.setCaretPosition(0, 0);
    }

    private static void descriptor(StringBuilder sb, Descriptor d, String indent) {
        if (d == null) return;
        String[] fields = d.getFieldNames();
        if (fields.length == 0) return;
        sb.append(indent).append("Descriptor:\n");
        for (String f : fields) {
            sb.append(indent).append("  ").append(f).append(" = ").append(Values.summary(d.getFieldValue(f))).append('\n');
        }
    }
}
