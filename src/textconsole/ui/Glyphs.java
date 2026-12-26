package textconsole.ui;

/**
 * The characters used for frames and graphics. Two sets:
 * <ul>
 *   <li><b>extended</b>: the IBM PC "extended ASCII" (code page 437) line-drawing, block and arrow
 *       glyphs (sent as their Unicode equivalents), e.g. {@code ┌─┐ ║ █ ▒ ░ ▄ ·}</li>
 *   <li><b>ascii</b>: 7-bit ASCII only, e.g. {@code +-+ | # : .}, for terminals that cannot show them</li>
 * </ul>
 * The mode is chosen once at startup from the terminal's capabilities (or --ascii / --extended).
 */
public final class Glyphs {
    private Glyphs() {}

    private static volatile boolean extended;
    private static volatile boolean braille;

    public static void setExtended(boolean on) {
        extended = on;
    }

    public static boolean extended() {
        return extended;
    }

    /** Braille dot charts (2x4 dots per cell); only used together with the extended map. */
    public static void setBraille(boolean on) {
        braille = on;
    }

    public static boolean braille() {
        return braille && extended;
    }

    public static boolean isBraille(char c) {
        return c >= 0x2800 && c <= 0x28FF;
    }

    /** Dot bit for column dx (0..1) and row dy (0..3) inside a braille cell. */
    private static final int[][] BRAILLE_BITS = {
            {0x01, 0x02, 0x04, 0x40},
            {0x08, 0x10, 0x20, 0x80}
    };

    public static int brailleBit(int dx, int dy) {
        return BRAILLE_BITS[dx][dy];
    }

    public static char brailleChar(int mask) {
        return (char) (0x2800 + (mask & 0xFF));
    }

    private static char pick(char ext, char ascii) {
        return extended ? ext : ascii;
    }

    // lines
    public static char hLine() { return pick('─', '-'); }
    public static char vLine() { return pick('│', '|'); }
    public static char cornerBL() { return pick('└', '+'); }
    public static char cornerBR() { return pick('┘', '+'); }
    public static char cornerTL() { return pick('┌', '+'); }
    public static char cornerTR() { return pick('┐', '+'); }
    public static char teeUp() { return pick('┴', '-'); }
    public static char teeLeft() { return pick('┤', '|'); }

    /** A horizontal rule of the given width, for text sections. */
    public static String rule(int width) {
        return String.valueOf(hLine()).repeat(width);
    }

    // chart elements
    public static char guideDot() { return pick('·', '.'); }
    public static char fullBlock() { return pick('█', '#'); }
    public static char lowerHalfBlock() { return pick('▄', '#'); }
    public static char mediumShade() { return pick('▒', '.'); }
    public static char lightShade() { return pick('░', ' '); }
    public static char thresholdMark() { return pick('║', '|'); }

    /**
     * True for characters in code page 437's graphic set (box drawing, blocks, shades, arrows and
     * the dot glyphs), i.e. what the extended map can show.
     */
    public static boolean isCp437Graphic(char c) {
        return CP437_GRAPHICS.indexOf(c) >= 0;
    }

    private static final String CP437_GRAPHICS =
            "░▒▓│┤╡╢╖╕╣║╗╝╜╛┐└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀■" // 0xB0-0xDF, 0xFE
            + "·∙•◘○◙♂♀♪♫☼►◄↕‼¶§▬↨↑↓→←∟↔▲▼⌂☺☻♥♦♣♠";            // dots and 0x01-0x1F, 0x7F glyphs
}
