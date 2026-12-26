package textconsole.terminal;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.terminal.ansi.UnixLikeTerminal;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * A Lanterna terminal for the native Windows console (cmd.exe, PowerShell, Windows Terminal).
 * Lanterna 3.1 has no Windows console support of its own; Windows 10+ consoles understand
 * ANSI/VT sequences, so this switches the console into raw VT mode with kernel32 calls and
 * lets Lanterna's ANSI terminal do the rest.
 */
public final class WindowsConsoleTerminal extends UnixLikeTerminal {

    // static: UnixLikeTerminal's constructor calls our overrides before instance fields are initialized
    private static MemorySegment in;
    private static MemorySegment out;
    private static int savedInMode = -1;
    private static int savedOutMode = -1;
    private static int savedInCp;
    private static int savedOutCp;
    private static volatile int currentInMode;

    /** True if stdin and stdout are a Windows console that can be switched into VT mode. */
    public static boolean isAvailable() {
        try {
            MemorySegment i = Win32Console.stdHandle(Win32Console.STD_INPUT_HANDLE);
            MemorySegment o = Win32Console.stdHandle(Win32Console.STD_OUTPUT_HANDLE);
            if (Win32Console.getMode(i) < 0) return false;
            int om = Win32Console.getMode(o);
            if (om < 0) return false;
            // probe VT support (Windows 10 1607+), then put the original mode back
            if (!Win32Console.setMode(o, om | Win32Console.ENABLE_VIRTUAL_TERMINAL_PROCESSING)) return false;
            Win32Console.setMode(o, om);
            return true;
        } catch (Throwable t) {
            return false; // not Windows, or native access unavailable
        }
    }

    /** Fonts known to contain the braille patterns block (U+2800-U+28FF). */
    private static final String[] BRAILLE_FONTS = {
            "cascadia", "dejavu", "jetbrains mono", "iosevka", "fira code", "fira mono", "sarasa", "ubuntu mono",
            "noto sans mono", "source code pro", "meslo", "nerd font", "consolas nf"
    };

    /**
     * Whether this console can show braille. Under a pseudo console (ConPTY: Windows Terminal, the
     * IntelliJ / VS Code terminals, mintty) the hosting terminal renders with font fallback, so it
     * can. The classic console window (conhost) falls back to another font for braille on Windows 11
     * (build 22000+); older conhost versions don't, so there it depends on the console font: Consolas
     * and Lucida Console have no braille glyphs. (Environment variables such as WT_SESSION are not
     * used: a classic console window started from Windows Terminal inherits them.)
     */
    public static boolean supportsBraille() {
        String cls = Win32Console.consoleWindowClass();
        if (cls != null && !cls.equals("ConsoleWindowClass")) return true; // pseudo console host
        if (Win32Console.windowsBuild() >= 22000) return true;               // Windows 11 conhost
        try {
            String font = Win32Console.fontFaceName(Win32Console.stdHandle(Win32Console.STD_OUTPUT_HANDLE));
            if (font == null) return false;
            String f = font.toLowerCase(java.util.Locale.ROOT);
            for (String b : BRAILLE_FONTS) if (f.contains(b)) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    public static WindowsConsoleTerminal create() throws IOException {
        in = Win32Console.stdHandle(Win32Console.STD_INPUT_HANDLE);
        out = Win32Console.stdHandle(Win32Console.STD_OUTPUT_HANDLE);
        return new WindowsConsoleTerminal(new ConsoleInputStream(in), new FileOutputStream(FileDescriptor.out));
    }

    private WindowsConsoleTerminal(InputStream input, OutputStream output) throws IOException {
        super(input, output, StandardCharsets.UTF_8, CtrlCBehaviour.CTRL_C_KILLS_APPLICATION);
    }

    @Override
    protected void saveTerminalSettings() {
        savedInMode = Win32Console.getMode(in);
        savedOutMode = Win32Console.getMode(out);
        // output is written as UTF-8; input is read as UTF-16 with ReadConsoleW, so the input
        // code page is left alone (ReadFile on a UTF-8 console input misbehaves on Windows)
        savedInCp = 0;
        savedOutCp = Win32Console.outputCodePage();
        Win32Console.setCodePages(0, 65001);
        currentInMode = (savedInMode | Win32Console.ENABLE_VIRTUAL_TERMINAL_INPUT | Win32Console.ENABLE_EXTENDED_FLAGS)
                & ~Win32Console.ENABLE_QUICK_EDIT_MODE & ~Win32Console.ENABLE_MOUSE_INPUT & ~Win32Console.ENABLE_WINDOW_INPUT;
        Win32Console.setMode(in, currentInMode);
        Win32Console.setMode(out, savedOutMode | Win32Console.ENABLE_PROCESSED_OUTPUT
                | Win32Console.ENABLE_VIRTUAL_TERMINAL_PROCESSING);
    }

    @Override
    protected void restoreTerminalSettings() {
        if (savedInMode >= 0) {
            currentInMode = savedInMode; // later flag toggles from Lanterna apply on top of the original mode
            Win32Console.setMode(in, savedInMode);
        }
        if (savedOutMode >= 0) Win32Console.setMode(out, savedOutMode);
        Win32Console.setCodePages(savedInCp, savedOutCp);
    }

    private static void updateInputMode(int flag, boolean on) {
        currentInMode = on ? currentInMode | flag : currentInMode & ~flag;
        Win32Console.setMode(in, currentInMode);
    }

    @Override
    protected void keyEchoEnabled(boolean enabled) {
        updateInputMode(Win32Console.ENABLE_ECHO_INPUT, enabled);
    }

    @Override
    protected void canonicalMode(boolean enabled) {
        updateInputMode(Win32Console.ENABLE_LINE_INPUT, enabled);
    }

    @Override
    protected void keyStrokeSignalsEnabled(boolean enabled) {
        updateInputMode(Win32Console.ENABLE_PROCESSED_INPUT, enabled);
    }

    @Override
    protected TerminalSize findTerminalSize() {
        int[] s = Win32Console.windowSize(out);
        return s == null ? new TerminalSize(80, 24) : new TerminalSize(s[0], s[1]);
    }

    @Override
    protected void registerTerminalResizeListener(Runnable onResize) {
        // the console has no SIGWINCH; poll the window size
        Thread t = new Thread(() -> {
            int[] last = Win32Console.windowSize(out);
            while (true) {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    return;
                }
                int[] now = Win32Console.windowSize(out);
                if (now != null && (last == null || now[0] != last[0] || now[1] != last[1])) {
                    last = now;
                    onResize.run();
                }
            }
        }, "console-resize-watcher");
        t.setDaemon(true);
        t.start();
        onResize.run();
    }

    /**
     * On Windows, {@code System.in.available()} only reports input once Enter is pressed (it
     * emulates line mode), but Lanterna polls with {@code available()}. A background thread does
     * blocking {@code ReadConsoleW} calls instead and buffers the input as UTF-8 bytes.
     * <p>
     * The thread is started lazily, on first use: a read that begins while the console is still
     * in line mode keeps line semantics (it would wait for Enter), so it must only start after
     * the terminal has switched the console to raw mode.
     */
    private static final class ConsoleInputStream extends InputStream {
        private final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>();
        private final MemorySegment console;
        private boolean started;

        ConsoleInputStream(MemorySegment console) {
            this.console = console;
        }

        private synchronized void ensureStarted() {
            if (started) return;
            started = true;
            Thread t = new Thread(() -> {
                String s;
                boolean lastCr = false;
                while ((s = Win32Console.readConsole(console, 256)) != null) {
                    // raw console input sends Enter as a lone CR, which Lanterna's decoder does not
                    // map to KeyType.Enter (it knows LF and CR NUL): turn CR into LF, CR LF into one LF
                    StringBuilder sb = new StringBuilder(s.length());
                    for (int i = 0; i < s.length(); i++) {
                        char c = s.charAt(i);
                        if (c == '\n' && lastCr) { lastCr = false; continue; }
                        lastCr = c == '\r';
                        sb.append(lastCr ? '\n' : c);
                    }
                    for (byte b : sb.toString().getBytes(StandardCharsets.UTF_8)) queue.add(b & 0xFF);
                }
                queue.add(-1);
            }, "console-input-reader");
            t.setDaemon(true);
            t.start();
        }

        @Override
        public int read() throws IOException {
            ensureStarted();
            try {
                return queue.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            int first = read();
            if (first < 0) return -1;
            b[off] = (byte) first;
            int n = 1;
            Integer next;
            while (n < len && (next = queue.peek()) != null && next >= 0) {
                b[off + n++] = (byte) (int) queue.poll();
            }
            return n;
        }

        @Override
        public int available() {
            ensureStarted();
            return queue.size();
        }
    }
}
