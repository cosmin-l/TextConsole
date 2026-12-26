package textconsole.ui;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.gui2.BasicWindow;
import com.googlecode.lanterna.gui2.Borders;
import com.googlecode.lanterna.gui2.Button;
import com.googlecode.lanterna.gui2.Component;
import com.googlecode.lanterna.gui2.Direction;
import com.googlecode.lanterna.gui2.EmptySpace;
import com.googlecode.lanterna.gui2.GridLayout;
import com.googlecode.lanterna.gui2.Label;
import com.googlecode.lanterna.gui2.LayoutData;
import com.googlecode.lanterna.gui2.LinearLayout;
import com.googlecode.lanterna.gui2.Panel;
import com.googlecode.lanterna.gui2.TextBox;
import com.googlecode.lanterna.gui2.Window;
import com.googlecode.lanterna.gui2.WindowBasedTextGUI;
import com.googlecode.lanterna.gui2.WindowListenerAdapter;
import com.googlecode.lanterna.gui2.dialogs.MessageDialog;
import com.googlecode.lanterna.gui2.dialogs.MessageDialogButton;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import textconsole.util.Fmt;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** GUI helpers: background work, dialogs and layout shortcuts. */
public final class Ui {
    private Ui() {}

    private static WindowBasedTextGUI gui;
    private static final ExecutorService WORKERS = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "jmx-worker");
        t.setDaemon(true);
        return t;
    });

    public static void init(WindowBasedTextGUI g) {
        gui = g;
    }

    public static WindowBasedTextGUI gui() {
        return gui;
    }

    public static TerminalSize screenSize() {
        return gui.getScreen().getTerminalSize();
    }

    /** Runs on the GUI thread (queued). Safe to call from any thread. */
    public static void later(Runnable r) {
        try {
            // an exception escaping a queued task would end Lanterna's event loop (and the app)
            gui.getGUIThread().invokeLater(() -> {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    try { error("Unexpected error", e); } catch (RuntimeException ignored) { }
                }
            });
        } catch (IllegalStateException ignored) {
            // GUI already stopped
        }
    }

    /** Runs {@code work} in the background, then {@code ok} on the GUI thread. Errors are shown in a dialog. */
    public static <T> void async(Callable<T> work, Consumer<T> ok) {
        async(work, ok, t -> error("Error", t));
    }

    public static <T> void async(Callable<T> work, Consumer<T> ok, Consumer<Throwable> err) {
        WORKERS.execute(() -> {
            try {
                T result = work.call();
                later(() -> ok.accept(result));
            } catch (Throwable t) {
                later(() -> err.accept(t));
            }
        });
    }

    public static void error(String title, Throwable t) {
        MessageDialog.showMessageDialog(gui, title, wrap(Fmt.error(t), 70), MessageDialogButton.OK);
    }

    public static void message(String title, String text) {
        MessageDialog.showMessageDialog(gui, title, wrap(text, 70), MessageDialogButton.OK);
    }

    public static boolean confirm(String title, String text) {
        return MessageDialog.showMessageDialog(gui, title, wrap(text, 70),
                MessageDialogButton.Yes, MessageDialogButton.No) == MessageDialogButton.Yes;
    }

    /** Word-wraps long lines for message dialogs. */
    public static String wrap(String text, int width) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            while (line.length() > width) {
                int cut = line.lastIndexOf(' ', width);
                if (cut <= 0) cut = width;
                out.append(line, 0, cut).append('\n');
                line = line.substring(cut).stripLeading();
            }
            out.append(line).append('\n');
        }
        return out.toString().stripTrailing();
    }

    /** Shows a scrollable, read-only text window (used for stack traces, values, results). */
    public static void showText(String title, String text) {
        TerminalSize ss = screenSize();
        int w = Math.max(40, ss.getColumns() - 10);
        int h = Math.max(8, ss.getRows() - 10);
        BasicWindow win = new BasicWindow(title);
        win.setHints(List.of(Window.Hint.MODAL, Window.Hint.CENTERED));
        TextBox tb = readOnlyText(new TerminalSize(w, h));
        tb.setText(text);
        tb.setCaretPosition(0, 0);
        Panel p = new Panel(new LinearLayout(Direction.VERTICAL));
        p.addComponent(tb, LinearLayout.createLayoutData(LinearLayout.Alignment.Fill, LinearLayout.GrowPolicy.CanGrow));
        Panel buttons = hbox(new Button("Close", win::close));
        p.addComponent(buttons, LinearLayout.createLayoutData(LinearLayout.Alignment.End));
        win.setComponent(p);
        closeOnEscape(win);
        gui.addWindowAndWait(win);
    }

    public static void closeOnEscape(Window win) {
        win.addWindowListener(new WindowListenerAdapter() {
            @Override
            public void onUnhandledInput(Window basePane, KeyStroke keyStroke, AtomicBoolean hasBeenHandled) {
                if (keyStroke.getKeyType() == KeyType.Escape) {
                    basePane.close();
                    hasBeenHandled.set(true);
                }
            }
        });
    }

    public static TextBox readOnlyText(TerminalSize size) {
        TextBox tb = new TextBox(size, TextBox.Style.MULTI_LINE);
        tb.setReadOnly(true);
        return tb;
    }

    public static Panel hbox(Component... cs) {
        Panel p = new Panel(new LinearLayout(Direction.HORIZONTAL).setSpacing(1));
        for (Component c : cs) p.addComponent(c);
        return p;
    }

    public static Panel vbox(Component... cs) {
        Panel p = new Panel(new LinearLayout(Direction.VERTICAL));
        for (Component c : cs) p.addComponent(c);
        return p;
    }

    public static LayoutData fillGrid() {
        return GridLayout.createLayoutData(GridLayout.Alignment.FILL, GridLayout.Alignment.FILL, true, true);
    }

    public static LayoutData fillGrid(int hspan, int vspan) {
        return GridLayout.createLayoutData(GridLayout.Alignment.FILL, GridLayout.Alignment.FILL, true, true, hspan, vspan);
    }

    public static LayoutData hfillGrid() {
        return GridLayout.createLayoutData(GridLayout.Alignment.FILL, GridLayout.Alignment.BEGINNING, true, false);
    }

    public static LayoutData hfillGrid(int hspan) {
        return GridLayout.createLayoutData(GridLayout.Alignment.FILL, GridLayout.Alignment.BEGINNING, true, false, hspan, 1);
    }

    public static LayoutData fillLinear() {
        return LinearLayout.createLayoutData(LinearLayout.Alignment.Fill, LinearLayout.GrowPolicy.CanGrow);
    }

    public static GridLayout grid(int cols) {
        GridLayout gl = new GridLayout(cols);
        gl.setHorizontalSpacing(1);
        gl.setVerticalSpacing(0);
        gl.setLeftMarginSize(0);
        gl.setRightMarginSize(0);
        gl.setTopMarginSize(0);
        gl.setBottomMarginSize(0);
        return gl;
    }

    public static Component titled(String title, Component c) {
        return c.withBorder(Borders.singleLine(title));
    }

    public static Label label(String text) {
        return new Label(text);
    }

    public static EmptySpace space() {
        return new EmptySpace(new TerminalSize(1, 1));
    }

    /** Keeps the caret (and therefore the scroll position) of a read-only text box when replacing its text. */
    public static void setTextKeepPosition(TextBox tb, String text) {
        if (text.equals(tb.getText())) return;
        var caret = tb.getCaretPosition();
        tb.setText(text);
        int row = Math.min(caret.getRow(), Math.max(0, tb.getLineCount() - 1));
        tb.setCaretPosition(row, caret.getColumn());
    }
}
