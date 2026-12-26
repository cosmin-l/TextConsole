# TextConsole

A terminal re-implementation of **JConsole**, built on [Lanterna](https://github.com/mabe02/lanterna) 3.1.2.
Frames, charts, scroll bars and widgets are drawn with the IBM PC "extended ASCII" (code page 437)
line-drawing and block graphics (`╔═╗ ┌─┐ █ ▄ ▒ ░ ·`) when the terminal can show them, and with
plain 7-bit ASCII (`+-+ | # .`) otherwise.

## Screenshots

**Overview**: heap, threads, classes and CPU charts (braille-dot graphics)

![Overview tab](docs/screenshots/overview.png)

**Memory**: heap chart, details, and per-pool usage bars

![Memory tab](docs/screenshots/memory.png)

**Threads**: thread count chart, thread list and stack trace of the selected thread

![Threads tab](docs/screenshots/threads.png)

**MBeans**: MBean tree with attributes, operations, notifications and metadata

![MBeans tab](docs/screenshots/mbeans.png)

## Build & run

```
build.cmd            (Windows)     or     sh build.sh     (Linux/macOS/Git Bash)
java -jar out/textconsole.jar [options] [pid | host:port | service:jmx:...]
out\TextConsole\TextConsole.exe [options] [...]     (the native executable, no Java needed)
```

The build makes the jar, then uses `jpackage` to make a native launcher with its own trimmed
Java runtime: `out/TextConsole/TextConsole.exe` on Windows (a console program, so it runs in the
terminal it is started from), `out/TextConsole/bin/TextConsole` on Linux, and
`out/TextConsole.app` on macOS. Copy the whole `out/TextConsole` folder (about 80 MB) to use it
on another machine. Pass `--jar-only` to the build script to skip this step.

Maven also works: `mvn package`, which produces `target/textconsole-1.0.0.jar`.
You need JDK 22 or later. The Attach API in `jdk.attach` lists and attaches to local processes,
and on Windows the Foreign Function API drives the console.

It runs inside the terminal you start it from: cmd.exe, PowerShell, Windows Terminal or
Git Bash on Windows 10+, or any terminal on Linux/macOS. Lanterna 3.1 can't drive these Windows
terminals itself, so `src/textconsole/terminal/` adds two small terminals:

* `WindowsConsoleTerminal`: for the native console. It uses kernel32 to switch the console to
  raw VT mode and puts it back on exit.
* `MsysTerminal`: for Git Bash's mintty (and MSYS2/Cygwin), where stdin/stdout are pty pipes,
  not a console. It runs the MSYS `stty.exe` to switch the pty into raw mode, read the window size
  and restore the settings on exit.

If neither applies, it opens Lanterna's terminal emulator window instead.

### IntelliJ IDEA

IntelliJ's Run window is not a terminal: it can't position the cursor, so no full-screen terminal
program can draw there. Use the shared run configuration **"TextConsole (IDE terminal)"**
(`.idea/runConfigurations/`) instead. It runs `run-dev.cmd`, which always recompiles all sources
into `target/classes` with `javac` and then starts TextConsole in IntelliJ's **Terminal** tool
window, which is a real terminal. (`run-dev.cmd` also works on its own from any console, and
passes its arguments on to TextConsole.) If you start the plain Java run configuration,
TextConsole explains this in the Run window and opens its own terminal window.
When running from the classes rather than the jar, add `--enable-native-access=ALL-UNNAMED`
to the `java` command to silence the JDK's native-access warning.

| Option          | Meaning                                                            |
|-----------------|--------------------------------------------------------------------|
| `-interval=n`   | polling interval in seconds (default 4, same as jconsole)          |
| `--text`        | force a text terminal (already the default whenever started from a console) |
| `--swing`       | use Lanterna's built-in terminal emulator window instead           |
| `--extended`    | force the extended ASCII (code page 437) graphics                  |
| `--ascii`       | force plain 7-bit ASCII graphics                                   |
| `--braille`     | force braille-dot charts (`--no-braille`: block charts)            |
| `--self`        | monitor the TextConsole JVM itself                                 |

If you give no connection, the **New Connection** dialog opens: pick a local process,
or enter `host:port` / a JMX service URL with an optional user name, password and SSL.
To make a remote JVM reachable, start it with
`-Dcom.sun.management.jmxremote.port=9010 -Dcom.sun.management.jmxremote.authenticate=false -Dcom.sun.management.jmxremote.ssl=false`.

## Features (JConsole parity)

* **Connections**: local processes via the Attach API (the local management agent starts automatically),
  remote RMI/JMX with credentials and SSL, several connections at once (Ctrl+O to switch),
  connection-lost detection with reconnect, and chart history that survives a reconnect.
* **Overview**: heap memory, threads, classes and CPU usage charts, with a time range from 1 min to All.
* **Memory**: chart for heap, non-heap or any memory pool; details (used, committed, max, peak,
  thresholds, GC time per collector); bar chart of every pool (pools over their usage threshold turn red);
  Perform GC; set a usage threshold; reset peak; verbose GC.
* **Threads**: live/peak/daemon chart; thread list with a filter; per-thread details
  (state, lock and owner, blocked/waited counts, CPU time, allocated bytes, stack trace with locked
  monitors and synchronizers); **Detect Deadlock**; full thread dump.
* **Classes**: loaded / total loaded chart, counters, Verbose Output switch.
* **VM Summary**: VM, uptime, CPU and compile time, threads, classes, memory, GC, OS, physical and swap memory,
  VM arguments, class / library / boot class path, plus a system properties viewer.
* **MBeans**: MBean tree (auto-refreshed on registration/unregistration; `type` key first, like jconsole);
  **Attributes**: view (composite/tabular data is expanded), edit writable values, plot numeric attributes over time;
  **Operations**: invoke with typed parameters (primitives, wrappers, String, BigDecimal/BigInteger, ObjectName, arrays);
  **Notifications**: subscribe, unsubscribe, clear, view details; **Metadata**: MBeanInfo, descriptors,
  attributes, operations, notifications, constructors.
* **Save chart data (CSV)** from the View menu.

## Keys

`F1`..`F6` (or `Alt+1`..`6`) switch tabs · `F10` opens the menu · `Esc` focuses the tab bar ·
`Tab` and the arrow keys move between controls · `Enter` activates · `Ctrl+N` new connection ·
`Ctrl+O` switch connection · `Ctrl+R` reconnect · `Ctrl+U` refresh now · `Ctrl+W` close connection · `Ctrl+Q` quit.

## Source layout

```
src/textconsole/TextConsole.java     entry point, command line, terminal setup
src/textconsole/jmx/                 connection (local attach / remote), poller, snapshots
src/textconsole/model/               time series storage, time ranges
src/textconsole/ui/                  main window, session, glyph screen and themes, chart/bar/tab widgets, dialogs
src/textconsole/ui/tabs/             Overview, Memory, Threads, Classes, VM Summary, MBeans
```

## Graphics modes

By default the extended (code page 437) graphics are used on the Windows console, IntelliJ's
terminal, Lanterna's terminal window, Git Bash/mintty (unless the locale names another charset),
and other terminals with a UTF-8 locale (`LANG`/`LC_ALL`/`LC_CTYPE`). Anything else, such as a
non-UTF-8 locale or `TERM=dumb`, gets the ASCII style. `--extended` / `--ascii` override the choice.
Glyphs outside code page 437 that Lanterna would draw (e.g. `▸`) are mapped to ASCII in either mode.

### Braille charts

With the extended graphics, charts and the memory pool bars are drawn with braille dots
(U+2800-U+28FF): every character
cell is a 2x4 dot matrix, giving charts 2x the horizontal and 4x the vertical resolution and pool
bars 2x the horizontal resolution (used = full dot columns, committed = middle band, free = baseline,
usage threshold = one full dot column), with the usage percentage (and size, in wide columns) after it;
heap and non-heap pools side by side when the panel is wide enough (stacked otherwise).
Braille is
outside code page 437, so it is used only where it will show: Lanterna's terminal window, terminals
running under a pseudo console (Windows Terminal, the IntelliJ and VS Code terminals), Git Bash/mintty
and UTF-8 terminals on Linux/macOS. The classic Windows console qualifies on Windows 11, or on older
Windows with a console font that has braille (e.g. Cascadia). Otherwise charts use the block style.
`--braille` / `--no-braille` override the choice.
