package textconsole.terminal;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/** Minimal kernel32 console API through the Java Foreign Function API (no JNA needed). */
final class Win32Console {
    private Win32Console() {}

    static final int STD_INPUT_HANDLE = -10;
    static final int STD_OUTPUT_HANDLE = -11;

    // input modes
    static final int ENABLE_PROCESSED_INPUT = 0x0001;
    static final int ENABLE_LINE_INPUT = 0x0002;
    static final int ENABLE_ECHO_INPUT = 0x0004;
    static final int ENABLE_WINDOW_INPUT = 0x0008;
    static final int ENABLE_MOUSE_INPUT = 0x0010;
    static final int ENABLE_QUICK_EDIT_MODE = 0x0040;
    static final int ENABLE_EXTENDED_FLAGS = 0x0080;
    static final int ENABLE_VIRTUAL_TERMINAL_INPUT = 0x0200;
    // output modes
    static final int ENABLE_PROCESSED_OUTPUT = 0x0001;
    static final int ENABLE_VIRTUAL_TERMINAL_PROCESSING = 0x0004;

    private static final MethodHandle GET_STD_HANDLE;
    private static final MethodHandle GET_CONSOLE_MODE;
    private static final MethodHandle SET_CONSOLE_MODE;
    private static final MethodHandle GET_SCREEN_BUFFER_INFO;
    private static final MethodHandle GET_CONSOLE_CP;
    private static final MethodHandle GET_CONSOLE_OUTPUT_CP;
    private static final MethodHandle SET_CONSOLE_CP;
    private static final MethodHandle SET_CONSOLE_OUTPUT_CP;

    static {
        Linker linker = Linker.nativeLinker();
        SymbolLookup k32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
        GET_STD_HANDLE = linker.downcallHandle(k32.find("GetStdHandle").orElseThrow(),
                FunctionDescriptor.of(ADDRESS, JAVA_INT));
        GET_CONSOLE_MODE = linker.downcallHandle(k32.find("GetConsoleMode").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        SET_CONSOLE_MODE = linker.downcallHandle(k32.find("SetConsoleMode").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        GET_SCREEN_BUFFER_INFO = linker.downcallHandle(k32.find("GetConsoleScreenBufferInfo").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        GET_CONSOLE_CP = linker.downcallHandle(k32.find("GetConsoleCP").orElseThrow(), FunctionDescriptor.of(JAVA_INT));
        GET_CONSOLE_OUTPUT_CP = linker.downcallHandle(k32.find("GetConsoleOutputCP").orElseThrow(), FunctionDescriptor.of(JAVA_INT));
        SET_CONSOLE_CP = linker.downcallHandle(k32.find("SetConsoleCP").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT));
        SET_CONSOLE_OUTPUT_CP = linker.downcallHandle(k32.find("SetConsoleOutputCP").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT));
    }

    private static final MethodHandle READ_CONSOLE_W = Linker.nativeLinker().downcallHandle(
            SymbolLookup.libraryLookup("kernel32", Arena.global()).find("ReadConsoleW").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));

    /**
     * Blocking read of UTF-16 characters from the console (independent of the input code page).
     * Returns the characters read, or null on failure.
     */
    static String readConsole(MemorySegment in, int maxChars) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment buf = a.allocate(maxChars * 2L, 2);
            MemorySegment read = a.allocate(JAVA_INT);
            int ok = (int) READ_CONSOLE_W.invokeExact(in, buf, maxChars, read, MemorySegment.NULL);
            if (ok == 0) return null;
            int n = read.get(JAVA_INT, 0);
            char[] cs = new char[n];
            for (int i = 0; i < n; i++) cs[i] = buf.get(java.lang.foreign.ValueLayout.JAVA_CHAR, i * 2L);
            return new String(cs);
        } catch (Throwable t) {
            return null;
        }
    }

    private static final MethodHandle GET_CURRENT_CONSOLE_FONT_EX = Linker.nativeLinker().downcallHandle(
            SymbolLookup.libraryLookup("kernel32", Arena.global()).find("GetCurrentConsoleFontEx").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));

    private static final MethodHandle GET_CONSOLE_WINDOW = Linker.nativeLinker().downcallHandle(
            SymbolLookup.libraryLookup("kernel32", Arena.global()).find("GetConsoleWindow").orElseThrow(),
            FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle GET_CLASS_NAME = Linker.nativeLinker().downcallHandle(
            SymbolLookup.libraryLookup("user32", Arena.global()).find("GetClassNameW").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));

    /**
     * Window class of the console window: "ConsoleWindowClass" for the classic console host,
     * "PseudoConsoleWindow" under ConPTY (Windows Terminal, IDE terminals, ...); null if none.
     */
    static String consoleWindowClass() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment hwnd = (MemorySegment) GET_CONSOLE_WINDOW.invokeExact();
            if (hwnd.address() == 0) return null;
            MemorySegment buf = a.allocate(512, 2);
            int n = (int) GET_CLASS_NAME.invokeExact(hwnd, buf, 256);
            if (n <= 0) return null;
            char[] cs = new char[n];
            for (int i = 0; i < n; i++) cs[i] = buf.get(java.lang.foreign.ValueLayout.JAVA_CHAR, i * 2L);
            return new String(cs);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Windows build number (e.g. 22631), from ntdll's RtlGetVersion; 0 if unavailable. */
    static int windowsBuild() {
        try (Arena a = Arena.ofConfined()) {
            MethodHandle rtlGetVersion = Linker.nativeLinker().downcallHandle(
                    SymbolLookup.libraryLookup("ntdll", Arena.global()).find("RtlGetVersion").orElseThrow(),
                    FunctionDescriptor.of(JAVA_INT, ADDRESS));
            // OSVERSIONINFOW: size, major, minor, build, platform, WCHAR[128]
            MemorySegment info = a.allocate(276, 4);
            info.set(JAVA_INT, 0, 276);
            int status = (int) rtlGetVersion.invokeExact(info);
            return status == 0 ? info.get(JAVA_INT, 12) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Face name of the console's current font (e.g. "Consolas"), or null if unavailable. */
    static String fontFaceName(MemorySegment out) {
        try (Arena a = Arena.ofConfined()) {
            // CONSOLE_FONT_INFOEX: ULONG cbSize, DWORD nFont, COORD size, UINT family, UINT weight, WCHAR FaceName[32]
            MemorySegment info = a.allocate(84, 4);
            info.set(JAVA_INT, 0, 84);
            int ok = (int) GET_CURRENT_CONSOLE_FONT_EX.invokeExact(out, 0, info);
            if (ok == 0) return null;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 32; i++) {
                char c = info.get(java.lang.foreign.ValueLayout.JAVA_CHAR, 20 + i * 2L);
                if (c == 0) break;
                sb.append(c);
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    static MemorySegment stdHandle(int which) {
        try {
            return (MemorySegment) GET_STD_HANDLE.invokeExact(which);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** Returns the console mode of the handle, or -1 if the handle is not a console. */
    static int getMode(MemorySegment handle) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment mode = a.allocate(JAVA_INT);
            int ok = (int) GET_CONSOLE_MODE.invokeExact(handle, mode);
            return ok == 0 ? -1 : mode.get(JAVA_INT, 0);
        } catch (Throwable t) {
            return -1;
        }
    }

    static boolean setMode(MemorySegment handle, int mode) {
        try {
            return (int) SET_CONSOLE_MODE.invokeExact(handle, mode) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Visible window size as {columns, rows}, or null if unavailable. */
    static int[] windowSize(MemorySegment out) {
        try (Arena a = Arena.ofConfined()) {
            // CONSOLE_SCREEN_BUFFER_INFO: COORD size, COORD cursor, WORD attr, SMALL_RECT window, COORD max = 22 bytes
            MemorySegment info = a.allocate(22, 2);
            int ok = (int) GET_SCREEN_BUFFER_INFO.invokeExact(out, info);
            if (ok == 0) return null;
            short left = info.get(JAVA_SHORT, 10), top = info.get(JAVA_SHORT, 12);
            short right = info.get(JAVA_SHORT, 14), bottom = info.get(JAVA_SHORT, 16);
            return new int[]{right - left + 1, bottom - top + 1};
        } catch (Throwable t) {
            return null;
        }
    }

    static int inputCodePage() {
        try { return (int) GET_CONSOLE_CP.invokeExact(); } catch (Throwable t) { return 0; }
    }

    static int outputCodePage() {
        try { return (int) GET_CONSOLE_OUTPUT_CP.invokeExact(); } catch (Throwable t) { return 0; }
    }

    static void setCodePages(int in, int out) {
        try {
            if (in > 0) { int ignored = (int) SET_CONSOLE_CP.invokeExact(in); }
            if (out > 0) { int ignored = (int) SET_CONSOLE_OUTPUT_CP.invokeExact(out); }
        } catch (Throwable ignored) { }
    }
}
