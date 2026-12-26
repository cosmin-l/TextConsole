package textconsole.terminal;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.terminal.ansi.UnixLikeTerminal;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Terminal for Git Bash's mintty window (and other MSYS2 / Cygwin ptys). There, stdin/stdout
 * are not a Windows console but pipes backed by an MSYS pseudo terminal, which understands
 * ANSI sequences. Raw mode and the window size are handled with the MSYS {@code stty.exe},
 * run with our stdin inherited so it acts on the right pty.
 */
public final class MsysTerminal extends UnixLikeTerminal {

    // static: UnixLikeTerminal's constructor calls our overrides before instance fields are initialized
    private static String stty;
    private static String savedSettings;

    /** True if stdin is an MSYS/Cygwin pty that stty can control (e.g. Git Bash / mintty). */
    public static boolean isAvailable() {
        if (System.getenv("MSYSTEM") == null && System.getenv("TERM") == null) return false;
        String s = findStty();
        if (s == null) return false;
        try {
            stty = s;
            return run("-g") != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static MsysTerminal create() throws IOException {
        if (stty == null) stty = findStty();
        if (stty == null) throw new IOException("stty.exe not found");
        return new MsysTerminal();
    }

    private MsysTerminal() throws IOException {
        super(new BufferedPipeInputStream(new FileInputStream(FileDescriptor.in)),
                new FileOutputStream(FileDescriptor.out), StandardCharsets.UTF_8,
                CtrlCBehaviour.CTRL_C_KILLS_APPLICATION);
    }

    /** Looks for the MSYS stty next to the shell: PATH first, then the usual Git for Windows folders. */
    static String findStty() {
        List<String> dirs = new ArrayList<>();
        String path = System.getenv("PATH");
        if (path != null) dirs.addAll(List.of(path.split(File.pathSeparator)));
        for (String env : new String[]{"EXEPATH", "GIT_INSTALL_ROOT"}) {
            String root = System.getenv(env);
            if (root != null) {
                dirs.add(root + "\\usr\\bin");
                dirs.add(root + "\\..\\usr\\bin");
            }
        }
        dirs.add("C:\\Program Files\\Git\\usr\\bin");
        dirs.add("C:\\msys64\\usr\\bin");
        dirs.add("C:\\cygwin64\\bin");
        for (String d : dirs) {
            if (d.isBlank()) continue;
            File f = new File(d.trim(), "stty.exe");
            if (f.isFile()) return f.getAbsolutePath();
        }
        return null;
    }

    /** Runs stty on our own terminal (stdin inherited); returns its output, or null on failure. */
    private static String run(String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add(stty);
        cmd.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(cmd)
                    .redirectInput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            p.getInputStream().transferTo(out);
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            return p.exitValue() == 0 ? out.toString(StandardCharsets.UTF_8).trim() : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @Override
    protected void saveTerminalSettings() throws IOException {
        savedSettings = run("-g");
        if (savedSettings == null) throw new IOException("stdin is not a terminal (stty -g failed)");
        // no XON/XOFF flow control: it would swallow Ctrl+Q / Ctrl+S (Ctrl+Q is the quit key)
        run("-ixon", "-ixoff");
    }

    @Override
    protected void restoreTerminalSettings() {
        if (savedSettings != null) run(savedSettings);
    }

    @Override
    protected void keyEchoEnabled(boolean enabled) {
        run(enabled ? "echo" : "-echo");
    }

    @Override
    protected void canonicalMode(boolean enabled) {
        if (enabled) {
            run("icanon");
        } else {
            run("-icanon", "min", "1", "time", "0");
        }
    }

    @Override
    protected void keyStrokeSignalsEnabled(boolean enabled) {
        run(enabled ? "isig" : "-isig");
    }

    @Override
    protected TerminalSize findTerminalSize() {
        String s = run("size");
        if (s != null) {
            String[] parts = s.split("\\s+");
            if (parts.length == 2) {
                try {
                    int rows = Integer.parseInt(parts[0]), cols = Integer.parseInt(parts[1]);
                    if (rows > 0 && cols > 0) return new TerminalSize(cols, rows);
                } catch (NumberFormatException ignored) { }
            }
        }
        return new TerminalSize(80, 24);
    }

    @Override
    protected void registerTerminalResizeListener(Runnable onResize) {
        // no SIGWINCH for a Java process on Windows: poll "stty size"
        Thread t = new Thread(() -> {
            TerminalSize last = findTerminalSize();
            while (true) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                TerminalSize now = findTerminalSize();
                if (!now.equals(last)) {
                    last = now;
                    onResize.run();
                }
            }
        }, "pty-resize-watcher");
        t.setDaemon(true);
        t.start();
        onResize.run();
    }

    /**
     * Reads the stdin pipe on a background thread so {@code available()} (which Lanterna polls)
     * is reliable. Started lazily, once raw mode is on.
     */
    private static final class BufferedPipeInputStream extends InputStream {
        private final java.util.concurrent.LinkedBlockingQueue<Integer> queue = new java.util.concurrent.LinkedBlockingQueue<>();
        private final InputStream source;
        private boolean started;

        BufferedPipeInputStream(InputStream source) {
            this.source = source;
        }

        private synchronized void ensureStarted() {
            if (started) return;
            started = true;
            Thread t = new Thread(() -> {
                byte[] buf = new byte[256];
                boolean lastCr = false;
                try {
                    int n;
                    while ((n = source.read(buf)) >= 0) {
                        // Lanterna does not decode a lone CR as Enter (only LF, or CR NUL); a pty
                        // without icrnl sends CR for Enter: turn CR into LF, CR LF into one LF
                        for (int i = 0; i < n; i++) {
                            int b = buf[i] & 0xFF;
                            if (b == '\n' && lastCr) { lastCr = false; continue; }
                            lastCr = b == '\r';
                            queue.add(lastCr ? (int) '\n' : b);
                        }
                    }
                } catch (IOException ignored) {
                }
                queue.add(-1);
            }, "pty-input-reader");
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
