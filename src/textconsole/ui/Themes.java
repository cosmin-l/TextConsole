package textconsole.ui;

import com.googlecode.lanterna.bundle.LanternaThemes;
import com.googlecode.lanterna.graphics.PropertyTheme;
import com.googlecode.lanterna.graphics.Theme;

import java.io.InputStream;
import java.util.Properties;

/** Themes for the two glyph modes. */
public final class Themes {
    private Themes() {}

    private static final String DECORATION = "com.googlecode.lanterna.gui2.DefaultWindowDecorationRenderer";

    /**
     * Lanterna's default theme with code page 437 double-line window frames
     * ({@code ╔═╡ Title ╞═╗}); inner panels keep single lines. Falls back to the plain
     * default theme if the theme file can't be read.
     */
    public static Theme extended() {
        Properties p = new Properties();
        try (InputStream in = LanternaThemes.class.getClassLoader().getResourceAsStream("default-theme.properties")) {
            if (in == null) return LanternaThemes.getDefaultTheme();
            p.load(in);
        } catch (Exception e) {
            return LanternaThemes.getDefaultTheme();
        }
        p.setProperty(DECORATION + ".char[HORIZONTAL_LINE]", "═");
        p.setProperty(DECORATION + ".char[VERTICAL_LINE]", "║");
        p.setProperty(DECORATION + ".char[TOP_LEFT_CORNER]", "╔");
        p.setProperty(DECORATION + ".char[TOP_RIGHT_CORNER]", "╗");
        p.setProperty(DECORATION + ".char[BOTTOM_LEFT_CORNER]", "╚");
        p.setProperty(DECORATION + ".char[BOTTOM_RIGHT_CORNER]", "╝");
        p.setProperty(DECORATION + ".char[TITLE_SEPARATOR_LEFT]", "╡");
        p.setProperty(DECORATION + ".char[TITLE_SEPARATOR_RIGHT]", "╞");
        p.setProperty(DECORATION + ".property[TITLE_PADDING]", "true");
        try {
            return new PropertyTheme(p);
        } catch (Exception e) {
            return LanternaThemes.getDefaultTheme();
        }
    }
}
