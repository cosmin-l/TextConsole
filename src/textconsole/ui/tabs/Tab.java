package textconsole.ui.tabs;

import com.googlecode.lanterna.gui2.Component;
import com.googlecode.lanterna.gui2.Interactable;
import textconsole.jmx.Snapshot;

/** One of the JConsole tabs (Overview, Memory, Threads, Classes, VM Summary, MBeans). */
public interface Tab {
    String title();

    Component component();

    /** Called on the GUI thread with each new sample while the tab is visible. */
    void update(Snapshot s);

    /** Called when the tab becomes visible. */
    default void activated(Snapshot last) {
        if (last != null) update(last);
    }

    /** The component that should get focus when the user enters the tab. */
    default Interactable defaultFocus() {
        return null;
    }

    default void dispose() { }
}
