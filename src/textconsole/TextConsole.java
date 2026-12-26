package textconsole;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.DefaultWindowManager;
import com.googlecode.lanterna.gui2.EmptySpace;
import com.googlecode.lanterna.gui2.MultiWindowTextGUI;
import com.googlecode.lanterna.screen.Screen;
import com.googlecode.lanterna.terminal.DefaultTerminalFactory;
import com.googlecode.lanterna.terminal.Terminal;
import com.googlecode.lanterna.terminal.swing.TerminalEmulatorAutoCloseTrigger;
import textconsole.jmx.ConnectionSpec;
import textconsole.terminal.MsysTerminal;
import textconsole.terminal.WindowsConsoleTerminal;
import textconsole.ui.GlyphScreen;
import textconsole.ui.Glyphs;
import textconsole.ui.Themes;
import textconsole.ui.MainWindow;
import textconsole.ui.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * TextConsole - a terminal (Lanterna, ASCII graphics) re-implementation of JConsole.
 *
 * <pre>
 * Usage: textconsole [-interval=n] [--text | --swing] [--self] [pid | host:port | service:jmx:... ]...
 * </pre>
 */
public final class TextConsole {

    private TextConsole() {}

    public static void main(String[] args) throws Exception {
        long interval = 4000;
        boolean forceText = false, forceSwing = false;
        Boolean extendedGlyphs = null; // null = detect from the terminal
        Boolean brailleCharts = null;  // null = detect from the terminal
        List<ConnectionSpec> targets = new ArrayList<>();
        for (String a : args) {
            if (a.startsWith("-interval=")) {
                interval = (long) (Double.parseDouble(a.substring("-interval=".length())) * 1000);
            } else if (a.equals("--text") || a.equals("-text")) {
                forceText = true;
            } else if (a.equals("--swing") || a.equals("-swing")) {
                forceSwing = true;
            } else if (a.equals("--ascii") || a.equals("-ascii")) {
                extendedGlyphs = false;
            } else if (a.equals("--extended") || a.equals("-extended")) {
                extendedGlyphs = true;
            } else if (a.equals("--braille") || a.equals("-braille")) {
                brailleCharts = true;
            } else if (a.equals("--no-braille") || a.equals("-no-braille")) {
                brailleCharts = false;
            } else if (a.equals("--self") || a.equals("-self")) {
                targets.add(ConnectionSpec.self());
            } else if (a.equals("-h") || a.equals("--help") || a.equals("-help")) {
                usage();
                return;
            } else if (a.startsWith("-")) {
                System.err.println("Unknown option: " + a);
                usage();
                System.exit(1);
            } else {
                targets.add(ConnectionSpec.parse(a));
            }
        }

        DefaultTerminalFactory factory = new DefaultTerminalFactory()
                .setTerminalEmulatorTitle(MainWindow.TITLE)
                .setInitialTerminalSize(new TerminalSize(140, 45))
                .setTerminalEmulatorFrameAutoCloseTrigger(TerminalEmulatorAutoCloseTrigger.CloseOnExitPrivateMode);
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
        Terminal terminal;
        if (windows && !forceSwing && WindowsConsoleTerminal.isAvailable()) {
            // cmd.exe / PowerShell / Windows Terminal: run right in the console
            terminal = WindowsConsoleTerminal.create();
        } else if (windows && !forceSwing && MsysTerminal.isAvailable()) {
            // Git Bash (mintty) / MSYS2 / Cygwin pty: run right in that terminal
            terminal = MsysTerminal.create();
        } else {
            if (forceSwing) factory.setPreferTerminalEmulator(true);
            else if (forceText) factory.setForceTextTerminal(true);
            // no usable console (e.g. an IDE run window): Lanterna opens its terminal emulator window
            else if (windows) factory.setPreferTerminalEmulator(true);
            if (!forceSwing && startedByIntelliJ()) {
                System.out.println("""
                        TextConsole is a full-screen terminal application, and IntelliJ's Run window is not a terminal
                        (it can't position the cursor), so it is opening in its own terminal window instead.
                        To run it inside IntelliJ, use the "TextConsole (IDE terminal)" run configuration:
                        it builds the project and starts TextConsole in IntelliJ's Terminal tool window.""");
            }
            terminal = factory.createTerminal();
        }
        if (terminal instanceof java.awt.Window w) {
            // closing the emulator window quits the application
            w.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosing(java.awt.event.WindowEvent e) {
                    System.exit(0);
                }
            });
        }
        Glyphs.setExtended(extendedGlyphs != null ? extendedGlyphs : supportsExtendedGlyphs(terminal));
        Glyphs.setBraille(brailleCharts != null ? brailleCharts : Glyphs.extended() && supportsBraille(terminal));
        Screen screen = new GlyphScreen(terminal);
        screen.startScreen();
        try {
            run(screen, interval, targets);
        } finally {
            try { screen.stopScreen(); } catch (Exception ignored) { }
            // restores the console / tty modes (raw mode, echo, code page)
            try { terminal.close(); } catch (Exception ignored) { }
        }
        System.exit(0);
    }

    static void run(Screen screen, long interval, List<ConnectionSpec> targets) {
        MultiWindowTextGUI gui = new MultiWindowTextGUI(screen, new DefaultWindowManager(),
                new EmptySpace(TextColor.ANSI.BLUE));
        if (Glyphs.extended()) gui.setTheme(Themes.extended());
        Ui.init(gui);
        MainWindow main = new MainWindow(interval);
        gui.addWindow(main);
        Ui.later(() -> {
            if (targets.isEmpty()) {
                main.newConnection();
            } else {
                for (ConnectionSpec t : targets) main.connect(t);
            }
        });
        main.waitUntilClosed();
    }

    /**
     * Whether the terminal can show the code page 437 "extended ASCII" graphics (sent as Unicode).
     * <ul>
     *   <li>Windows console: yes (we switch its output to UTF-8 and VT mode)</li>
     *   <li>Lanterna's Swing/AWT emulator window: yes</li>
     *   <li>mintty / MSYS: yes, unless the locale says a non-UTF-8 charset (mintty defaults to UTF-8)</li>
     *   <li>other terminals (Linux, macOS): only with a UTF-8 locale and a TERM other than "dumb"</li>
     * </ul>
     */
    static boolean supportsExtendedGlyphs(Terminal terminal) {
        if (terminal instanceof WindowsConsoleTerminal) return true;
        if (terminal instanceof java.awt.Component) return true;
        if ("dumb".equals(System.getenv("TERM"))) return false;
        Boolean utf8 = localeIsUtf8();
        if (terminal instanceof MsysTerminal) return utf8 == null || utf8;
        return utf8 != null && utf8;
    }

    /**
     * Whether charts can use braille dots (U+2800-U+28FF, outside code page 437):
     * the Swing/AWT window always (Java font fallback); the Windows console depending on the host
     * and font (see {@link WindowsConsoleTerminal#supportsBraille()}); mintty and other UTF-8
     * terminals yes, as they fall back to a font that has the glyphs.
     */
    static boolean supportsBraille(Terminal terminal) {
        if (terminal instanceof java.awt.Component) return true;
        if (terminal instanceof WindowsConsoleTerminal) return WindowsConsoleTerminal.supportsBraille();
        return supportsExtendedGlyphs(terminal);
    }

    /** UTF-8-ness of the locale (LC_ALL, then LC_CTYPE, then LANG); null if none is set. */
    private static Boolean localeIsUtf8() {
        for (String var : new String[]{"LC_ALL", "LC_CTYPE", "LANG"}) {
            String v = System.getenv(var);
            if (v != null && !v.isBlank()) {
                String u = v.toUpperCase(Locale.ROOT);
                return u.contains("UTF-8") || u.contains("UTF8");
            }
        }
        return null;
    }

    /** True when launched by an IntelliJ run configuration (its launcher agent is on the command line). */
    private static boolean startedByIntelliJ() {
        try {
            for (String arg : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                if (arg.contains("idea_rt") || arg.startsWith("-Didea.launcher")) return true;
            }
        } catch (Exception ignored) { }
        return System.getProperty("idea.launcher.port") != null;
    }

    private static void usage() {
        System.out.println("""
                Usage: textconsole [options] [connection ...]

                Options:
                  -interval=n   set the update interval to n seconds (default 4)
                  --text        force a text terminal (the default when started from a console)
                  --swing       use the built-in Swing terminal emulator window instead
                  --extended    draw frames and charts with the extended ASCII (code page 437) graphics
                  --ascii       draw with plain 7-bit ASCII only
                  --braille     draw charts with braille dots (2x4 per character, needs a font with braille)
                  --no-braille  draw charts with block characters
                                (default: extended if the terminal supports it, otherwise ascii)
                  --self        monitor this TextConsole JVM itself
                  -h, --help    show this help

                Connection:
                  pid                     a local Java process id (attach API)
                  host:port               a remote JMX agent (RMI)
                  service:jmx:<url>       any JMX service URL

                Examples:
                  textconsole 12345
                  textconsole -interval=2 myserver:9010
                  textconsole service:jmx:rmi:///jndi/rmi://myserver:9010/jmxrmi
                """);
    }
}
