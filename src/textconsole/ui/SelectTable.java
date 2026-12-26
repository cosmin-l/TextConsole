package textconsole.ui;

import com.googlecode.lanterna.gui2.table.DefaultTableRenderer;
import com.googlecode.lanterna.gui2.table.Table;
import com.googlecode.lanterna.gui2.table.TableCellBorderStyle;
import com.googlecode.lanterna.gui2.table.TableModel;
import com.googlecode.lanterna.input.KeyStroke;

import java.util.List;

/** A {@link Table} that reports selection changes and can replace its rows while keeping the selection. */
public class SelectTable<V> extends Table<V> {

    private Runnable onSelectionChanged = () -> { };

    @SafeVarargs
    public SelectTable(String... columns) {
        super(columns);
        DefaultTableRenderer<V> r = new DefaultTableRenderer<>();
        r.setHeaderVerticalBorderStyle(TableCellBorderStyle.None);
        r.setCellVerticalBorderStyle(TableCellBorderStyle.None);
        r.setHeaderHorizontalBorderStyle(TableCellBorderStyle.EmptySpace);
        r.setCellHorizontalBorderStyle(TableCellBorderStyle.EmptySpace);
        r.setAllowPartialColumn(true);
        setRenderer(r);
    }

    public SelectTable<V> setOnSelectionChanged(Runnable r) {
        this.onSelectionChanged = r;
        return this;
    }

    @Override
    public Result handleKeyStroke(KeyStroke keyStroke) {
        int before = getSelectedRow();
        Result r = super.handleKeyStroke(keyStroke);
        if (getSelectedRow() != before) onSelectionChanged.run();
        return r;
    }

    /** Replaces all rows. The selected row index is preserved (clamped). */
    public void setRows(List<List<V>> rows) {
        int sel = getSelectedRow();
        TableModel<V> m = getTableModel();
        // rebuild in place: update existing rows, add/remove the difference
        int common = Math.min(m.getRowCount(), rows.size());
        for (int r = 0; r < common; r++) {
            List<V> nr = rows.get(r);
            for (int c = 0; c < m.getColumnCount() && c < nr.size(); c++) {
                V old = m.getCell(c, r);
                if (old == null ? nr.get(c) != null : !old.equals(nr.get(c))) m.setCell(c, r, nr.get(c));
            }
        }
        while (m.getRowCount() > rows.size()) m.removeRow(m.getRowCount() - 1);
        for (int r = common; r < rows.size(); r++) m.addRow(rows.get(r));
        if (m.getRowCount() > 0) {
            int ns = Math.max(0, Math.min(sel, m.getRowCount() - 1));
            if (ns != getSelectedRow()) setSelectedRow(ns);
        }
        invalidate();
    }
}
