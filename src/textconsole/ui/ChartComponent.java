package textconsole.ui;

import com.googlecode.lanterna.SGR;
import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.gui2.AbstractComponent;
import com.googlecode.lanterna.gui2.ComponentRenderer;
import com.googlecode.lanterna.gui2.TextGUIGraphics;
import textconsole.model.TimeRange;
import textconsole.model.TimeSeries;
import textconsole.util.Fmt;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;

/**
 * An ASCII time series plotter, the text-mode equivalent of JConsole's "Plotter" charts.
 *
 * <pre>
 *  Heap Memory Usage
 *  256 Mb|                         ----------
 *        |               ##########
 *  128 Mb|     ####   ###############
 *        |##########################
 *     0 b+---------------------------------
 *         12:01                       12:06
 *  # Used: 120 Mb   - Committed: 200 Mb
 * </pre>
 */
public class ChartComponent extends AbstractComponent<ChartComponent> {

    public enum Style { AREA, LINE }

    public record Series(String label, TimeSeries ts, TextColor color, char mark, Style style) {}

    public enum Unit { BYTES, COUNT, PERCENT }

    private volatile List<Series> series = List.of();
    private volatile String title;
    private volatile Unit unit;
    private volatile TimeRange range = TimeRange.ALL;
    private volatile String emptyText = "No data yet";
    private volatile boolean heavyLines = true;

    public ChartComponent(String title, Unit unit) {
        this.title = title;
        this.unit = unit;
    }

    public ChartComponent setSeries(List<Series> s) {
        this.series = List.copyOf(s);
        invalidate();
        return this;
    }

    public List<Series> getSeries() {
        return series;
    }

    public ChartComponent setTitle(String t) {
        this.title = t;
        invalidate();
        return this;
    }

    public ChartComponent setUnit(Unit u) {
        this.unit = u;
        invalidate();
        return this;
    }

    public ChartComponent setRange(TimeRange r) {
        this.range = r;
        invalidate();
        return this;
    }

    public TimeRange getRange() {
        return range;
    }

    /**
     * Heavy (default) or thin line series. Heavy: two braille dots thick (with two-dot-wide steps), or double box lines
     * ({@code ═ ║ ╔ ╗ ╚ ╝}) in the block style. Areas and ASCII rendering are unaffected.
     */
    public ChartComponent setHeavyLines(boolean heavy) {
        this.heavyLines = heavy;
        invalidate();
        return this;
    }

    public ChartComponent setEmptyText(String t) {
        this.emptyText = t;
        invalidate();
        return this;
    }

    /** Called after new samples arrive so the chart is redrawn. */
    public void refresh() {
        invalidate();
    }

    String format(double v) {
        return switch (unit) {
            case BYTES -> Fmt.bytes(v);
            case PERCENT -> String.format(java.util.Locale.ROOT, v >= 10 || v == 0 ? "%.0f%%" : "%.1f%%", v);
            case COUNT -> Fmt.number(v);
        };
    }

    static double niceCeil(double x, boolean binary) {
        if (!(x > 0)) return 1;
        double unitSize = 1;
        if (binary) {
            while (x / unitSize >= 1024) unitSize *= 1024;
        }
        double v = x / unitSize;
        double mag = Math.pow(10, Math.floor(Math.log10(v)));
        double[] steps = {1, 1.2, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10};
        for (double s : steps) {
            if (s * mag >= v - 1e-9) return s * mag * unitSize;
        }
        return 10 * mag * unitSize;
    }

    @Override
    protected ComponentRenderer<ChartComponent> createDefaultRenderer() {
        return new ComponentRenderer<>() {
            @Override
            public TerminalSize getPreferredSize(ChartComponent component) {
                return new TerminalSize(40, 8);
            }

            @Override
            public void drawComponent(TextGUIGraphics g, ChartComponent c) {
                c.paint(g);
            }
        };
    }

    private void paint(TextGUIGraphics g) {
        int w = g.getSize().getColumns();
        int h = g.getSize().getRows();
        g.applyThemeStyle(getThemeDefinition().getNormal());
        TextColor fg = g.getForegroundColor();
        TextColor bg = g.getBackgroundColor();
        g.fill(' ');
        if (w < 10 || h < 2) return;

        List<Series> ss = series;
        int row = 0;
        if (title != null && !title.isEmpty()) {
            g.enableModifiers(SGR.BOLD);
            g.putString(0, 0, Fmt.trunc(title, w));
            g.disableModifiers(SGR.BOLD);
            row = 1;
        }
        int legendRows = legendLines(ss, w);
        int plotH = h - row - legendRows - 2; // 2 = x axis + time labels
        if (plotH < 2) {
            drawLegend(g, ss, h - legendRows, w, fg);
            return;
        }

        long to = Long.MIN_VALUE, first = Long.MAX_VALUE;
        for (Series s : ss) {
            to = Math.max(to, s.ts().lastTime());
            first = Math.min(first, s.ts().firstTime());
        }
        if (to == Long.MIN_VALUE) {
            to = System.currentTimeMillis();
            first = to;
        }
        long from = range.millis() < 0 ? first : to - range.millis();
        if (to - from < 10_000) from = to - 60_000; // at least one minute wide

        double max = Double.NaN;
        for (Series s : ss) {
            double m = s.ts().max(from, to);
            if (!Double.isNaN(m) && (Double.isNaN(max) || m > max)) max = m;
        }
        boolean hasData = !Double.isNaN(max);
        double yMax = unit == Unit.PERCENT && hasData && max <= 0 ? 1 : niceCeil(hasData ? max : 1, unit == Unit.BYTES);
        if (unit == Unit.COUNT && yMax < 5) yMax = Math.max(yMax, 5);

        String top = format(yMax), mid = format(yMax / 2), bot = format(0);
        int labW = Math.max(top.length(), Math.max(mid.length(), bot.length()));
        int axisX = labW;
        int plotX = axisX + 1;
        // extended map: keep plot lines off the panel's right edge (the frame would join with them)
        int plotW = w - plotX - (Glyphs.extended() ? 1 : 0);
        if (plotW < 4) return;

        // y axis + labels
        g.setForegroundColor(fg);
        int midRow = row + (plotH - 1) / 2;
        for (int r = 0; r < plotH; r++) g.setCharacter(axisX, row + r, Glyphs.vLine());
        g.putString(labW - top.length(), row, top);
        g.setCharacter(axisX, row, Glyphs.teeLeft());
        if (plotH >= 5) {
            g.putString(labW - mid.length(), midRow, mid);
            g.setCharacter(axisX, midRow, Glyphs.teeLeft());
        }
        // faint guide lines
        for (int x = plotX; x < w; x += 2) {
            g.setCharacter(x, row, Glyphs.guideDot());
            if (plotH >= 5) g.setCharacter(x, midRow, Glyphs.guideDot());
        }
        // x axis
        int axisRow = row + plotH;
        g.putString(labW - bot.length(), axisRow, bot);
        g.setCharacter(axisX, axisRow, Glyphs.cornerBL());
        for (int x = plotX; x < w; x++) g.setCharacter(x, axisRow, Glyphs.hLine());
        // time labels
        long span = to - from;
        String l = Fmt.shortTime(from, span), r = Fmt.shortTime(to, span);
        g.putString(plotX, axisRow + 1, l);
        if (plotW > l.length() + r.length() + 1) g.putString(w - r.length(), axisRow + 1, r);
        String m = Fmt.shortTime(from + span / 2, span);
        int mx = plotX + plotW / 2 - m.length() / 2;
        if (plotW > l.length() + r.length() + m.length() + 4) g.putString(mx, axisRow + 1, m);

        if (!hasData) {
            String t = emptyText;
            g.putString(plotX + Math.max(0, (plotW - t.length()) / 2), row + plotH / 2, Fmt.trunc(t, plotW));
        } else if (Glyphs.braille()) {
            drawBraille(g, ss, from, to, plotX, row, plotW, plotH, yMax);
        } else {
            for (int si = ss.size() - 1; si >= 0; si--) {
                Series s = ss.get(si);
                double[] vals = s.ts().resample(from, to, plotW);
                g.setForegroundColor(s.color());
                if (Glyphs.extended()) {
                    drawSeriesExtended(g, s, vals, plotX, row, plotH, yMax);
                    continue;
                }
                int prevY = -1;
                for (int col = 0; col < plotW; col++) {
                    double v = vals[col];
                    if (Double.isNaN(v) || v < 0) { prevY = -1; continue; }
                    int y = plotH - 1 - (int) Math.round(Math.min(v, yMax) / yMax * (plotH - 1));
                    int x = plotX + col;
                    if (s.style() == Style.AREA) {
                        for (int yy = y; yy < plotH; yy++) g.setCharacter(x, row + yy, s.mark());
                    } else {
                        if (prevY >= 0 && Math.abs(y - prevY) > 1) {
                            int a = Math.min(y, prevY) + 1, b = Math.max(y, prevY);
                            for (int yy = a; yy < b; yy++) g.setCharacter(x, row + yy, '|');
                        }
                        g.setCharacter(x, row + y, s.mark());
                    }
                    prevY = y;
                }
            }
        }
        g.setForegroundColor(fg);
        g.setBackgroundColor(bg);
        drawLegend(g, ss, h - legendRows, w, fg);
    }

    /**
     * Extended-map drawing: areas are solid blocks with half-row resolution (a lower half block
     * tops odd heights); lines are continuous step lines made of box-drawing segments and corners.
     */
    private void drawSeriesExtended(TextGUIGraphics g, Series s, double[] vals, int plotX, int row, int plotH, double yMax) {
        int prevY = -1;
        for (int col = 0; col < vals.length; col++) {
            double v = vals[col];
            int x = plotX + col;
            if (Double.isNaN(v) || v < 0) { prevY = -1; continue; }
            double frac = Math.min(v, yMax) / yMax;
            if (s.style() == Style.AREA) {
                int halves = (int) Math.round(frac * plotH * 2);
                if (halves == 0 && v > 0) halves = 1;
                int full = halves / 2;
                for (int k = 0; k < full; k++) g.setCharacter(x, row + plotH - 1 - k, Glyphs.fullBlock());
                if (halves % 2 == 1 && full < plotH) g.setCharacter(x, row + plotH - 1 - full, Glyphs.lowerHalfBlock());
                continue;
            }
            int y = plotH - 1 - (int) Math.round(frac * (plotH - 1));
            boolean hv = heavyLines;
            if (prevY < 0 || prevY == y) {
                g.setCharacter(x, row + y, hv ? '═' : '─');
            } else if (y < prevY) { // rising: ┘ at the old level, ┌ at the new one
                g.setCharacter(x, row + prevY, hv ? '╝' : '┘');
                for (int yy = y + 1; yy < prevY; yy++) g.setCharacter(x, row + yy, hv ? '║' : '│');
                g.setCharacter(x, row + y, hv ? '╔' : '┌');
            } else {                // falling: ┐ at the old level, └ at the new one
                g.setCharacter(x, row + prevY, hv ? '╗' : '┐');
                for (int yy = prevY + 1; yy < y; yy++) g.setCharacter(x, row + yy, hv ? '║' : '│');
                g.setCharacter(x, row + y, hv ? '╚' : '└');
            }
            prevY = y;
        }
    }

    /**
     * Braille rendering: every cell is a 2x4 dot matrix, so the plot has twice the columns and
     * four times the rows of the character grid. Series are rasterized onto that dot canvas
     * (areas filled from the bottom, lines joined by vertical runs) and packed into braille
     * characters. A cell takes the color of the last series that put a dot in it; areas are
     * drawn first so lines stay visible on top of them.
     */
    private void drawBraille(TextGUIGraphics g, List<Series> ss, long from, long to,
                             int plotX, int row, int plotW, int plotH, double yMax) {
        int dw = plotW * 2, dh = plotH * 4;
        int[][] mask = new int[plotH][plotW];
        TextColor[][] color = new TextColor[plotH][plotW];
        List<Series> order = new ArrayList<>();
        for (int i = ss.size() - 1; i >= 0; i--) if (ss.get(i).style() == Style.AREA) order.add(ss.get(i));
        for (int i = ss.size() - 1; i >= 0; i--) if (ss.get(i).style() == Style.LINE) order.add(ss.get(i));
        for (Series s : order) {
            double[] vals = s.ts().resample(from, to, dw);
            int prev = -1;
            for (int x = 0; x < dw; x++) {
                double v = vals[x];
                if (Double.isNaN(v) || v < 0) { prev = -1; continue; }
                double frac = Math.min(v, yMax) / yMax;
                if (s.style() == Style.AREA) {
                    int height = (int) Math.round(frac * dh);
                    if (height == 0 && v > 0) height = 1;
                    for (int k = 0; k < height; k++) dot(mask, color, x, dh - 1 - k, s.color());
                } else {
                    int y = dh - 1 - (int) Math.round(frac * (dh - 1));
                    int a = prev < 0 ? y : Math.min(prev, y), b = prev < 0 ? y : Math.max(prev, y);
                    for (int yy = a; yy <= b; yy++) {
                        dot(mask, color, x, yy, s.color());
                        if (heavyLines) {
                            // two dots tall (grow downwards, upwards on the bottom row) ...
                            dot(mask, color, x, yy + 1 < dh ? yy + 1 : yy - 1, s.color());
                            // ... and steps two dots wide, so they match the flat parts
                            if (a != b) dot(mask, color, x - 1, yy, s.color());
                        }
                    }
                    prev = y;
                }
            }
        }
        for (int cy = 0; cy < plotH; cy++) {
            for (int cx = 0; cx < plotW; cx++) {
                if (mask[cy][cx] == 0) continue; // keep the guide dots in empty cells
                g.setForegroundColor(color[cy][cx]);
                g.setCharacter(plotX + cx, row + cy, Glyphs.brailleChar(mask[cy][cx]));
            }
        }
    }

    private static void dot(int[][] mask, TextColor[][] color, int x, int y, TextColor c) {
        if (x < 0 || y < 0) return;
        int cx = x / 2, cy = y / 4;
        if (cy >= mask.length || cx >= mask[0].length) return;
        mask[cy][cx] |= Glyphs.brailleBit(x % 2, y % 4);
        color[cy][cx] = c;
    }

    private char legendMark(Series s) {
        if (Glyphs.braille()) return s.style() == Style.AREA ? '⣿' : heavyLines ? '⠶' : '⠒';
        if (!Glyphs.extended()) return s.mark();
        return s.style() == Style.AREA ? Glyphs.fullBlock() : heavyLines ? '═' : '─';
    }

    private List<String> legendItems(List<Series> ss) {
        List<String> items = new ArrayList<>();
        for (Series s : ss) {
            double last = s.ts().last();
            items.add(legendMark(s) + " " + s.label() + ": " + (Double.isNaN(last) || last < 0 ? "n/a" : format(last)));
        }
        return items;
    }

    private int legendLines(List<Series> ss, int w) {
        if (ss.isEmpty()) return 0;
        int x0 = Glyphs.extended() ? 1 : 0;
        int lines = 1, x = x0;
        for (String it : legendItems(ss)) {
            if (x > x0 && x + it.length() > w) { lines++; x = x0; }
            x += it.length() + 3;
        }
        return lines;
    }

    private void drawLegend(TextGUIGraphics g, List<Series> ss, int startRow, int w, TextColor fg) {
        List<String> items = legendItems(ss);
        int x0 = Glyphs.extended() ? 1 : 0; // a '─' legend mark next to the frame would join with it
        int x = x0, y = startRow;
        for (int i = 0; i < items.size(); i++) {
            String it = items.get(i);
            if (x > x0 && x + it.length() > w) { y++; x = x0; }
            g.setForegroundColor(ss.get(i).color());
            g.enableModifiers(SGR.BOLD);
            g.setCharacter(x, y, it.charAt(0));
            g.disableModifiers(SGR.BOLD);
            g.setForegroundColor(fg);
            g.putString(x + 1, y, Fmt.trunc(it.substring(1), Math.max(0, w - x - 1)));
            x += it.length() + 3;
        }
    }
}
