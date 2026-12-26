package textconsole.ui;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.gui2.BasicWindow;
import com.googlecode.lanterna.gui2.Button;
import com.googlecode.lanterna.gui2.CheckBox;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.RadioBoxList;
import com.googlecode.lanterna.gui2.TextBox;
import com.googlecode.lanterna.gui2.Window;
import textconsole.jmx.ConnectionSpec;
import textconsole.jmx.LocalVMs;

import java.util.ArrayList;
import java.util.List;

/** The "New Connection" dialog: pick a local process or enter a remote JMX address. */
public final class ConnectionDialog {
    private ConnectionDialog() {}

    private static final String LOCAL = "Local Process";
    private static final String REMOTE = "Remote Process";

    /** Shows the dialog; returns null if cancelled. */
    public static ConnectionSpec show() {
        TerminalSize ss = Ui.screenSize();
        int w = Math.max(60, Math.min(110, ss.getColumns() - 8));
        BasicWindow win = new BasicWindow("New Connection");
        win.setHints(List.of(Window.Hint.MODAL, Window.Hint.CENTERED));

        RadioBoxList<String> mode = new RadioBoxList<>();
        mode.addItem(LOCAL);
        mode.addItem(REMOTE);
        mode.setCheckedItemIndex(0);

        SelectTable<String> local = new SelectTable<>("Name", "PID");
        local.setPreferredSize(new TerminalSize(w - 4, Math.max(5, Math.min(14, ss.getRows() - 22))));
        List<LocalVMs.LocalVM> vms = new ArrayList<>();
        Runnable refresh = () -> {
            vms.clear();
            vms.addAll(LocalVMs.list());
            List<List<String>> rows = new ArrayList<>();
            for (LocalVMs.LocalVM vm : vms) rows.add(List.of(trunc(vm.displayName(), w - 14), vm.pid()));
            local.setRows(rows);
        };
        refresh.run();
        local.setOnSelectionChanged(() -> mode.setCheckedItemIndex(0));

        TextBox remote = new TextBox(new TerminalSize(w - 12, 1));
        TextBox user = new TextBox(new TerminalSize(20, 1));
        TextBox pass = new TextBox(new TerminalSize(20, 1)).setMask('*');
        CheckBox ssl = new CheckBox("Use SSL");
        remote.setTextChangeListener((t, byUser) -> { if (byUser) mode.setCheckedItemIndex(1); });

        ConnectionSpec[] result = {null};
        Runnable connect = () -> {
            if (mode.getCheckedItemIndex() == 1) {
                String target = remote.getText().trim();
                if (target.isEmpty()) {
                    Ui.message("New Connection", "Enter <hostname>:<port> or service:jmx:<protocol>:<sap>");
                    return;
                }
                result[0] = ConnectionSpec.remote(target, user.getText().trim(), pass.getText(), ssl.isChecked());
            } else {
                int i = local.getSelectedRow();
                if (i < 0 || i >= vms.size()) {
                    Ui.message("New Connection", "Select a local process.");
                    return;
                }
                LocalVMs.LocalVM vm = vms.get(i);
                result[0] = vm.self() ? ConnectionSpec.self() : ConnectionSpec.local(vm.pid(), vm.displayName());
            }
            win.close();
        };
        local.setSelectAction(connect);

        Panel p = new Panel(Ui.grid(1));
        p.addComponent(mode);
        p.addComponent(Ui.titled("Local Process  (Enter to connect)", local), Ui.fillGrid());
        Panel rp = new Panel(Ui.grid(2));
        rp.addComponent(new Label("Address:"));
        rp.addComponent(remote, Ui.hfillGrid());
        rp.addComponent(new Label(""));
        rp.addComponent(new Label("<hostname>:<port> or service:jmx:<protocol>:<sap>"));
        rp.addComponent(new Label("Username:"));
        rp.addComponent(Ui.hbox(user, new Label("Password:"), pass, ssl));
        p.addComponent(Ui.titled("Remote Process", rp), Ui.hfillGrid());
        p.addComponent(new Label("Note: local attach needs the same user and a JDK; remote needs -Dcom.sun.management.jmxremote.port=<port>"));
        p.addComponent(Ui.hbox(new Button("Connect", connect), new Button("Refresh", refresh), new Button("Cancel", win::close)));
        win.setComponent(p);
        Ui.closeOnEscape(win);
        win.setFocusedInteractable(local);
        Ui.gui().addWindowAndWait(win);
        return result[0];
    }

    private static String trunc(String s, int w) {
        return textconsole.util.Fmt.trunc(s, Math.max(10, w));
    }
}
