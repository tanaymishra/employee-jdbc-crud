package com.emp.ui;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders rows as an aligned, pure-ASCII table.
 *
 * <p>Column widths are computed from the content: every cell is measured, the
 * widest wins, and each column is padded to that width. Fixed widths are what
 * make console output look broken the first time somebody has a long name, so
 * nothing here is hard-coded except a per-column ceiling that truncates
 * runaway values with "...".</p>
 *
 * <p>Output uses {@code + - |} only. Box-drawing characters look better right
 * up until the terminal is running a code page that cannot show them, at which
 * point every border turns into mojibake. ASCII always renders.</p>
 *
 * <pre>
 * +----+----------+--------+
 * | ID | NAME     | SALARY |
 * +----+----------+--------+
 * |  1 | Aarav    |  10.00 |
 * +----+----------+--------+
 * </pre>
 */
public final class TableFormatter {

    /** Horizontal alignment of a column's cells. */
    public enum Align {
        LEFT,
        RIGHT
    }

    /** Longest a single cell may be before it is truncated. */
    private static final int MAX_CELL_WIDTH = 72;

    private static final String ELLIPSIS = "...";

    private final List<String> headers = new ArrayList<String>();
    private final List<Align> alignments = new ArrayList<Align>();
    private final List<List<String>> rows = new ArrayList<List<String>>();

    private String emptyMessage = "(no rows)";

    /**
     * Adds a left-aligned column.
     *
     * @param header the column heading
     * @return this formatter, for chaining
     */
    public TableFormatter column(String header) {
        return column(header, Align.LEFT);
    }

    /**
     * Adds a column.
     *
     * @param header the column heading
     * @param align how the cells in this column line up
     * @return this formatter, for chaining
     */
    public TableFormatter column(String header, Align align) {
        headers.add(header == null ? "" : header);
        alignments.add(align == null ? Align.LEFT : align);
        return this;
    }

    /**
     * Adds one row.
     *
     * <p>Short rows are padded with blanks and long rows are trimmed, so a
     * mismatch never throws in the middle of printing a report.</p>
     *
     * @param cells the cell values; {@code null} renders as an empty cell
     * @return this formatter, for chaining
     */
    public TableFormatter row(Object... cells) {
        List<String> row = new ArrayList<String>(headers.size());
        for (int i = 0; i < headers.size(); i++) {
            Object value = cells != null && i < cells.length ? cells[i] : null;
            row.add(truncate(value == null ? "" : String.valueOf(value)));
        }
        rows.add(row);
        return this;
    }

    /**
     * @param message what to print instead of a table when there are no rows
     * @return this formatter, for chaining
     */
    public TableFormatter emptyMessage(String message) {
        this.emptyMessage = message;
        return this;
    }

    /** @return how many rows have been added. */
    public int rowCount() {
        return rows.size();
    }

    /** @return the finished table, newline separated, without a trailing newline. */
    public String render() {
        if (headers.isEmpty()) {
            return emptyMessage;
        }
        if (rows.isEmpty()) {
            return emptyMessage;
        }

        int[] widths = new int[headers.size()];
        for (int i = 0; i < headers.size(); i++) {
            widths[i] = headers.get(i).length();
        }
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                widths[i] = Math.max(widths[i], row.get(i).length());
            }
        }

        String border = border(widths);
        StringBuilder sb = new StringBuilder();
        sb.append(border).append(System.lineSeparator());
        sb.append(renderRow(headers, widths, true)).append(System.lineSeparator());
        sb.append(border).append(System.lineSeparator());
        for (List<String> row : rows) {
            sb.append(renderRow(row, widths, false)).append(System.lineSeparator());
        }
        sb.append(border);
        return sb.toString();
    }

    /**
     * Renders the table straight to a stream.
     *
     * @param out where to write
     */
    public void print(PrintStream out) {
        out.println(render());
    }

    private String renderRow(List<String> cells, int[] widths, boolean header) {
        StringBuilder sb = new StringBuilder("|");
        for (int i = 0; i < widths.length; i++) {
            String cell = i < cells.size() ? cells.get(i) : "";
            // Headings always read better left-aligned, even over numbers.
            Align align = header ? Align.LEFT : alignments.get(i);
            sb.append(' ').append(pad(cell, widths[i], align)).append(" |");
        }
        return sb.toString();
    }

    private static String border(int[] widths) {
        StringBuilder sb = new StringBuilder("+");
        for (int width : widths) {
            sb.append(repeat('-', width + 2)).append('+');
        }
        return sb.toString();
    }

    private static String pad(String value, int width, Align align) {
        int padding = width - value.length();
        if (padding <= 0) {
            return value;
        }
        return align == Align.RIGHT ? repeat(' ', padding) + value : value + repeat(' ', padding);
    }

    private static String truncate(String value) {
        String flat = value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        if (flat.length() <= MAX_CELL_WIDTH) {
            return flat;
        }
        return flat.substring(0, MAX_CELL_WIDTH - ELLIPSIS.length()) + ELLIPSIS;
    }

    /**
     * @param ch the character to repeat
     * @param times how many times, negative counts as zero
     * @return the repeated string
     */
    public static String repeat(char ch, int times) {
        StringBuilder sb = new StringBuilder(Math.max(0, times));
        for (int i = 0; i < times; i++) {
            sb.append(ch);
        }
        return sb.toString();
    }
}
