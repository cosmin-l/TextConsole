package textconsole.ui.tabs;

import com.googlecode.lanterna.gui2.ComboBox;
import textconsole.model.TimeRange;
import textconsole.ui.ChartComponent;

import java.util.Arrays;
import java.util.List;

/** "Time Range:" combo box bound to one or more charts. */
final class TimeRangeCombo extends ComboBox<TimeRange> {

    TimeRangeCombo(List<ChartComponent> charts) {
        super(Arrays.asList(TimeRange.values()));
        setReadOnly(true);
        setDropDownNumberOfRows(10);
        setSelectedItem(TimeRange.ALL);
        addListener((sel, prev, byUser) -> {
            TimeRange r = getSelectedItem();
            for (ChartComponent c : charts) c.setRange(r);
        });
    }

    TimeRangeCombo(ChartComponent... charts) {
        this(List.of(charts));
    }
}
