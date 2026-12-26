package textconsole.ui;

import com.googlecode.lanterna.TerminalPosition;
import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextCharacter;
import com.googlecode.lanterna.graphics.AbstractTextGraphics;
import com.googlecode.lanterna.graphics.TextGraphics;
import com.googlecode.lanterna.screen.TerminalScreen;
import com.googlecode.lanterna.terminal.Terminal;

import java.io.IOException;

/**
 * A screen that filters every glyph Lanterna's GUI draws through the current {@link Glyphs} mode:
 * with the extended map, code page 437 line-drawing / block / arrow characters are kept and anything
 * outside that set is replaced; in ASCII mode all of them become plain 7-bit ASCII equivalents.
 */
public class GlyphScreen extends TerminalScreen {

    public GlyphScreen(Terminal terminal) throws IOException {
        super(terminal);
    }

    @Override
    public synchronized void setCharacter(int column, int row, TextCharacter screenCharacter) {
        if (screenCharacter != null) {
            String cs = screenCharacter.getCharacterString();
            char c = cs.length() == 1 ? cs.charAt(0) : 0;
            char a = translate(c);
            if (c != 0 && a != c) screenCharacter = screenCharacter.withCharacter(a);
        }
        super.setCharacter(column, row, screenCharacter);
    }

    @Override
    public void setCharacter(TerminalPosition position, TextCharacter screenCharacter) {
        setCharacter(position.getColumn(), position.getRow(), screenCharacter);
    }

    /**
     * The default screen graphics copies whole images (the GUI's window buffers) straight
     * into the screen buffer, bypassing {@link #setCharacter}. This one routes every cell
     * through the ASCII translation.
     */
    @Override
    public TextGraphics newTextGraphics() {
        return new AbstractTextGraphics() {
            @Override
            public TextGraphics setCharacter(int column, int row, TextCharacter character) {
                GlyphScreen.this.setCharacter(column, row, character);
                return this;
            }

            @Override
            public TextCharacter getCharacter(int column, int row) {
                return getBackCharacter(column, row);
            }

            @Override
            public TerminalSize getSize() {
                return getTerminalSize();
            }
        };
    }

    /**
     * Extended mode: CP437 graphics pass through, other graphic symbols fall back to ASCII.
     * ASCII mode: every graphic symbol is converted to ASCII.
     */
    static char translate(char c) {
        if (c < 0x80) return c;
        if (Glyphs.extended() && Glyphs.isCp437Graphic(c)) return c;
        if (Glyphs.braille() && Glyphs.isBraille(c)) return c;
        // braille the terminal can't show: blank stays blank, any dots become a block
        if (Glyphs.isBraille(c)) return c == 0x2800 ? ' ' : (Glyphs.extended() ? '█' : '#');
        return toAscii(c);
    }

    public static char toAscii(char c) {
        if (c < 0x80) return c;
        if (c >= 0x2500 && c <= 0x257F) return boxChar(c);
        if (c >= 0x2580 && c <= 0x259F) {
            return switch (c) {
                case 0x2591, 0x2592, 0x2593 -> ':'; // shades (scroll bar background)
                default -> '#';                      // full / partial blocks (trackers)
            };
        }
        return switch (c) {
            case 0x25B2, 0x25B4, 0x2191 -> '^';
            case 0x25BC, 0x25BE, 0x2193 -> 'v';
            case 0x25C4, 0x25C0, 0x25C2, 0x2190 -> '<';
            case 0x25BA, 0x25B6, 0x25B8, 0x2192 -> '>';
            case 0x2022, 0x25CF, 0x25CB, 0x25A0, 0x25A1 -> '*';
            case 0x2026 -> '~';
            case 0x00A0 -> ' ';
            default -> c;
        };
    }

    private static char boxChar(char c) {
        switch (c) {
            case 0x2500, 0x2501, 0x2504, 0x2505, 0x2508, 0x2509, 0x254C, 0x254D, 0x2550,
                 0x2574, 0x2576, 0x2578, 0x257A, 0x257C, 0x257E:
                return '-';
            case 0x2502, 0x2503, 0x2506, 0x2507, 0x250A, 0x250B, 0x254E, 0x254F, 0x2551,
                 0x2575, 0x2577, 0x2579, 0x257B, 0x257D, 0x257F:
                return '|';
            default:
                return '+';
        }
    }
}
