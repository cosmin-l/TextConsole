package textconsole.ui;

import com.googlecode.lanterna.SGR;
import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.AbstractComponent;
import com.googlecode.lanterna.gui2.ComponentRenderer;
import com.googlecode.lanterna.gui2.TextGUIGraphics;
import textconsole.jmx.Snapshot;
import textconsole.util.Fmt;

import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.List;

/**
 * Bar chart of memory pool usage (JConsole's "Heap / Non-Heap" bar panel). Heap pools and
 * non-heap pools are shown side by side in two columns when there is room (stacked otherwise).
 * Each pool takes two text rows: name and "pct size" on the left, the bar on the right.
 * Bars show used / committed / free and the usage threshold; pools over their usage threshold
 * are drawn in red, and the pool currently charted is highlighted.
 */
public class BarChartComponent extends AbstractComponent<BarChartComponent> {

    private volatile List<Snapshot.Pool> pools = List.of();
    private volatile String highlighted;

    public void setPools(List<Snapshot.Pool> pools) {
        this.pools = List.copyOf(pools);
        invalidate();
    }

    public void setHighlighted(String poolName) {
        this.highlighted = poolName;
        invalidate();
    }

    /** Text rows per bar. With 1 row the value goes right of the bar; with 2+ it goes under the name. */
    static final int BAR_ROWS = 1;
    /** Narrowest column worth splitting into (below this, heap and non-heap are stacked). */
    static final int MIN_COLUMN_WIDTH = 30;
    /** Width of the label column (the pool name; with tall bars also "pct size" under it). */
    static final int LABEL_WIDTH = 15;
    /** Columns at least this wide show " pct% size" after a one-row bar; narrower ones just " pct%". */
    static final int FULL_VALUE_MIN_WIDTH = 50;

    static int barRows() {
        return BAR_ROWS;
    }

    private List<Snapshot.Pool> poolsOf(MemoryType t) {
        List<Snapshot.Pool> out = new ArrayList<>();
        for (Snapshot.Pool p : pools) if (p.type() == t) out.add(p);
        return out;
    }

    private static int sectionRows(List<Snapshot.Pool> ps) {
        return ps.isEmpty() ? 0 : 1 + ps.size() * BAR_ROWS;
    }

    /** Two columns if both kinds of pools exist and each column gets at least MIN_COLUMN_WIDTH. */
    private boolean sideBySide(int width) {
        return !poolsOf(MemoryType.HEAP).isEmpty() && !poolsOf(MemoryType.NON_HEAP).isEmpty()
                && width >= 2 * MIN_COLUMN_WIDTH + 2;
    }

    @Override
    protected ComponentRenderer<BarChartComponent> createDefaultRenderer() {
        return new ComponentRenderer<>() {
            @Override
            public TerminalSize getPreferredSize(BarChartComponent c) {
                List<Snapshot.Pool> heap = c.poolsOf(MemoryType.HEAP), non = c.poolsOf(MemoryType.NON_HEAP);
                int known = c.getSize() == null ? 0 : c.getSize().getColumns();
                boolean two = c.sideBySide(known == 0 ? Integer.MAX_VALUE : known - 1);
                int rows = two ? Math.max(sectionRows(heap), sectionRows(non)) : sectionRows(heap) + sectionRows(non);
                return new TerminalSize(two ? 2 * MIN_COLUMN_WIDTH + 3 : MIN_COLUMN_WIDTH + 1, Math.max(3, rows));
            }

            @Override
            public void drawComponent(TextGUIGraphics g, BarChartComponent c) {
                c.paint(g);
            }
        };
    }

    private void paint(TextGUIGraphics g) {
        int w = g.getSize().getColumns();
        int h = g.getSize().getRows();
        g.applyThemeStyle(getThemeDefinition().getNormal());
        TextColor fg = g.getForegroundColor();
        g.fill(' ');
        List<Snapshot.Pool> heap = poolsOf(MemoryType.HEAP), non = poolsOf(MemoryType.NON_HEAP);
        if (heap.isEmpty() && non.isEmpty()) {
            g.putString(0, 0, "No memory pools");
            return;
        }
        int usable = w - 1; // keep the last column free: the panel frame would join a bar edge next to it
        if (sideBySide(usable)) {
            int colW = (usable - 2) / 2;
            drawSection(g, fg, "Heap", heap, 0, 0, colW, h);
            drawSection(g, fg, "Non-Heap", non, colW + 2, 0, usable - colW - 2, h);
        } else {
            int y = drawSection(g, fg, "Heap", heap, 0, 0, usable, h);
            drawSection(g, fg, "Non-Heap", non, 0, y, usable, h);
        }
    }

    /**
     * Short display names for the JVM's long pool names, so they fit the label column, e.g.
     * "CodeHeap 'non-profiled nmethods'" -> "Code unprof nm", "G1 Eden Space" -> "G1 Eden".
     */
    static String shortName(String name) {
        String s = name;
        if (s.startsWith("CodeHeap '") && s.endsWith("'")) {
            s = "Code " + s.substring(10, s.length() - 1)
                    .replace("non-profiled", "unprof").replace("profiled", "prof").replace("nmethods", "nm");
        }
        s = s.replace("Compressed Class Space", "Compr. Class");
        if (s.endsWith(" Space")) s = s.substring(0, s.length() - 6);
        return s;
    }

    /** Draws a heading and the pools' bars in the box at (x, y) of width cw; returns the next free row. */
    private int drawSection(TextGUIGraphics g, TextColor fg, String heading, List<Snapshot.Pool> ps,
                            int x, int y, int cw, int h) {
        if (ps.isEmpty() || y >= h) return y;
        g.enableModifiers(SGR.BOLD);
        g.putString(x, y++, Fmt.trunc(heading, cw));
        g.disableModifiers(SGR.BOLD);
        boolean valueRight = BAR_ROWS == 1;          // one-row bars: value to the right of the bar
        boolean fullValue = cw >= FULL_VALUE_MIN_WIDTH;
        int valueW = !valueRight ? 0 : fullValue ? 15 : 5; // " 100.0% 999 Mb" / " 29%"
        // full label width while the bar keeps at least 10 cells; narrower labels only in tight columns
        int labelW = Math.max(8, Math.min(LABEL_WIDTH, cw - 3 - valueW - 10));
        int barW = cw - labelW - 3 - valueW; // 1 space + 2 bar edges + value
        boolean ext = Glyphs.extended();
        for (Snapshot.Pool p : ps) {
            if (y >= h) break;
            int rows = Math.min(BAR_ROWS, h - y);
            boolean hl = p.name().equals(highlighted);
            if (hl) g.enableModifiers(SGR.REVERSE);
            g.putString(x, y, Fmt.pad(Fmt.trunc(shortName(p.name()), labelW), labelW));
            if (hl) g.disableModifiers(SGR.REVERSE);
            MemoryUsage u = p.usage();
            if (u != null) {
                long cap = u.getMax() > 0 ? u.getMax() : Math.max(1, u.getCommitted());
                double pct = 100.0 * u.getUsed() / cap;
                if (valueRight) {
                    String value = fullValue
                            ? String.format(java.util.Locale.ROOT, "%5.1f%% %s", pct, Fmt.bytes(u.getUsed()))
                            : String.format(java.util.Locale.ROOT, "%3.0f%%", pct);
                    g.putString(x + labelW + 3 + Math.max(0, barW) + 1, y, Fmt.trunc(value, valueW - 1));
                } else if (rows > 1) {
                    g.putString(x, y + 1, Fmt.trunc(String.format(java.util.Locale.ROOT, "%.1f%% %s", pct,
                            Fmt.bytes(u.getUsed())), labelW));
                }
                if (barW >= 4) {
                    int x0 = x + labelW + 2;
                    for (int r = 0; r < rows; r++) {
                        g.setCharacter(x0 - 1, y + r, ext ? Glyphs.vLine() : '[');
                        g.setCharacter(x0 + barW, y + r, ext ? Glyphs.vLine() : ']');
                    }
                    if (Glyphs.braille()) {
                        drawBrailleBar(g, p, u, cap, x0, y, barW, rows, fg);
                    } else {
                        drawBlockBar(g, p, u, cap, x0, y, barW, rows, fg);
                    }
                }
            }
            y += BAR_ROWS;
        }
        return y;
    }

    /** Block / ASCII bar: used, committed (shade), free (light shade) and the threshold mark. */
    private static void drawBlockBar(TextGUIGraphics g, Snapshot.Pool p, MemoryUsage u, long cap,
                                     int x0, int y, int barW, int rows, TextColor fg) {
        int used = (int) Math.round((double) u.getUsed() / cap * barW);
        int comm = (int) Math.round((double) u.getCommitted() / cap * barW);
        int thr = p.usageThresholdSupported() && p.usageThreshold() > 0
                ? (int) Math.min(barW - 1, Math.round((double) p.usageThreshold() / cap * barW)) : -1;
        for (int i = 0; i < barW; i++) {
            char ch = i < used ? Glyphs.fullBlock() : i < comm ? Glyphs.mediumShade() : Glyphs.lightShade();
            if (i == thr && i >= used) ch = Glyphs.thresholdMark();
            g.setForegroundColor(i < used ? (p.overThreshold() ? TextColor.ANSI.RED : TextColor.ANSI.GREEN) : fg);
            for (int r = 0; r < rows; r++) g.setCharacter(x0 + i, y + r, ch);
        }
        g.setForegroundColor(fg);
    }

    /**
     * Braille bar, {@code textRows} characters tall: two dot columns per character cell (twice the
     * horizontal resolution) and 4 dot rows per text row. Per dot column: used = full height (⣿),
     * committed but unused = a band through the middle half, free = a baseline on the bottom dot row,
     * usage threshold = a full-height column at its exact position (⡇ / ⢸).
     */
    private static void drawBrailleBar(TextGUIGraphics g, Snapshot.Pool p, MemoryUsage u, long cap,
                                       int x0, int y, int barW, int textRows, TextColor fg) {
        int dots = barW * 2;
        int dotRows = textRows * 4;
        int bandFrom = dotRows / 4, bandTo = dotRows * 3 / 4; // middle half: [bandFrom, bandTo)
        int used = (int) Math.round((double) u.getUsed() / cap * dots);
        int comm = (int) Math.round((double) u.getCommitted() / cap * dots);
        if (used == 0 && u.getUsed() > 0) used = 1;
        int thr = p.usageThresholdSupported() && p.usageThreshold() > 0
                ? (int) Math.min(dots - 1, Math.round((double) p.usageThreshold() / cap * dots)) : -1;
        TextColor usedColor = p.overThreshold() ? TextColor.ANSI.RED : TextColor.ANSI.GREEN;
        for (int i = 0; i < barW; i++) {
            int[] masks = new int[textRows];
            boolean anyUsed = false;
            for (int dx = 0; dx < 2; dx++) {
                int d = i * 2 + dx;
                int from, to; // dot rows [from, to) to set in this column
                if (d < used) { from = 0; to = dotRows; anyUsed = true; }
                else if (d == thr) { from = 0; to = dotRows; }
                else if (d < comm) { from = bandFrom; to = bandTo; }
                else { from = dotRows - 1; to = dotRows; }
                for (int dy = from; dy < to; dy++) masks[dy / 4] |= Glyphs.brailleBit(dx, dy % 4);
            }
            g.setForegroundColor(anyUsed ? usedColor : fg);
            for (int r = 0; r < textRows; r++) g.setCharacter(x0 + i, y + r, Glyphs.brailleChar(masks[r]));
        }
        g.setForegroundColor(fg);
    }
}
