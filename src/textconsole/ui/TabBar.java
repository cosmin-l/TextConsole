package textconsole.ui;

import com.googlecode.lanterna.SGR;
import com.googlecode.lanterna.TerminalPosition;
import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.gui2.AbstractInteractableComponent;
import com.googlecode.lanterna.gui2.InteractableRenderer;
import com.googlecode.lanterna.gui2.TextGUIGraphics;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * ASCII tab strip:  {@code | Overview |[ Memory ]| Threads | ...}
 * Left/Right switch tabs while focused; Enter/Down moves focus into the tab content.
 */
public class TabBar extends AbstractInteractableComponent<TabBar> {

    private final List<String> titles;
    private int selected;
    private IntConsumer onChange = i -> { };

    private final boolean functionKeys;

    public TabBar(List<String> titles) {
        this(titles, true);
    }

    /** @param functionKeys show "F1".."Fn" hints in front of the titles */
    public TabBar(List<String> titles, boolean functionKeys) {
        this.titles = List.copyOf(titles);
        this.functionKeys = functionKeys;
    }

    public TabBar setOnChange(IntConsumer c) {
        this.onChange = c;
        return this;
    }

    public int getSelected() {
        return selected;
    }

    public void select(int index) {
        if (index < 0 || index >= titles.size()) return;
        boolean changed = index != selected;
        selected = index;
        invalidate();
        if (changed) onChange.accept(index);
    }

    @Override
    protected Result handleKeyStroke(KeyStroke key) {
        KeyType t = key.getKeyType();
        if (t == KeyType.ArrowLeft) {
            select((selected - 1 + titles.size()) % titles.size());
            return Result.HANDLED;
        }
        if (t == KeyType.ArrowRight) {
            select((selected + 1) % titles.size());
            return Result.HANDLED;
        }
        if (t == KeyType.Enter) return Result.MOVE_FOCUS_DOWN;
        return super.handleKeyStroke(key);
    }

    private String label(int i) {
        return functionKeys ? " F" + (i + 1) + " " + titles.get(i) + " " : " " + titles.get(i) + " ";
    }

    @Override
    protected InteractableRenderer<TabBar> createDefaultRenderer() {
        return new InteractableRenderer<>() {
            @Override
            public TerminalPosition getCursorLocation(TabBar c) {
                return null;
            }

            @Override
            public TerminalSize getPreferredSize(TabBar c) {
                int w = 1;
                for (int i = 0; i < c.titles.size(); i++) w += c.label(i).length() + 2;
                return new TerminalSize(w, 2);
            }

            @Override
            public void drawComponent(TextGUIGraphics g, TabBar c) {
                g.applyThemeStyle(c.getThemeDefinition().getNormal());
                int w = g.getSize().getColumns();
                g.fill(' ');
                if (Glyphs.extended()) {
                    drawExtended(g, c, w);
                    return;
                }
                int x = 0;
                for (int i = 0; i < c.titles.size(); i++) {
                    String l = c.label(i);
                    boolean sel = i == c.selected;
                    g.putString(x, 0, sel ? "[" : "|");
                    if (sel) {
                        g.enableModifiers(SGR.REVERSE, SGR.BOLD);
                        if (!c.isFocused()) g.disableModifiers(SGR.REVERSE);
                    }
                    g.putString(x + 1, 0, l);
                    g.disableModifiers(SGR.REVERSE, SGR.BOLD);
                    g.putString(x + 1 + l.length(), 0, sel ? "]" : "|");
                    // underline row: open under the selected tab, like a notebook tab
                    char under = sel ? ' ' : '-';
                    for (int k = x; k < x + l.length() + 2 && k < w; k++) g.setCharacter(k, 1, under);
                    if (sel) {
                        g.setCharacter(x, 1, '+');
                        if (x + l.length() + 1 < w) g.setCharacter(x + l.length() + 1, 1, '+');
                    }
                    x += l.length() + 1;
                }
                for (int k = x + 1; k < w; k++) g.setCharacter(k, 1, '-');
            }
        };
    }

    /**
     * Extended map, notebook style:
     * <pre>
     *  │ F1 Overview │ F2 Memory │ F3 Threads │
     * ─┴─────────────┘           └────────────┴──────
     * </pre>
     */
    private static void drawExtended(TextGUIGraphics g, TabBar c, int w) {
        int x = 0;
        for (int k = 0; k < w; k++) g.setCharacter(k, 1, '─');
        for (int i = 0; i < c.titles.size(); i++) {
            String l = c.label(i);
            boolean sel = i == c.selected;
            int right = x + l.length() + 1;
            g.setCharacter(x, 0, '│');
            if (sel) {
                g.enableModifiers(SGR.BOLD);
                if (c.isFocused()) g.enableModifiers(SGR.REVERSE);
            }
            g.putString(x + 1, 0, l);
            g.disableModifiers(SGR.REVERSE, SGR.BOLD);
            if (right < w) g.setCharacter(right, 0, '│');
            if (sel) {
                for (int k = x + 1; k < right && k < w; k++) g.setCharacter(k, 1, ' ');
                g.setCharacter(x, 1, '┘');
                if (right < w) g.setCharacter(right, 1, '└');
            } else {
                if (g.getCharacter(x, 1).getCharacter() == '─') g.setCharacter(x, 1, '┴');
                if (right < w) g.setCharacter(right, 1, '┴');
            }
            x = right;
        }
    }
}
