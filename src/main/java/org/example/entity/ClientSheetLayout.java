package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * How a client's Excel sheet is built: which sheets, which columns in which order, the period and options.
 * The column catalog lives in the web app; the server only checks the shape and keeps it.
 */
@Data
@NoArgsConstructor
public class ClientSheetLayout {

    /** Layout format, so later versions can read older layouts. */
    private int version = 1;
    /** this_month, last_month, 30, 90, this_year, all or custom. */
    private String period = "this_month";
    /** Only for period = custom. */
    private LocalDate from;
    private LocalDate to;
    /** Adds a "Total" row under the order sheets. */
    private boolean totalsRow = true;
    private List<Sheet> sheets = new ArrayList<>();

    @Data
    @NoArgsConstructor
    public static class Sheet {
        /** summary, orders, dropship, stock, inventory, purchases… */
        private String key;
        /** Included in the workbook. */
        private boolean on = true;
        /** Tab name in Excel (blank = the usual name). */
        private String name;
        /** Ticked columns, in the order they appear in the sheet. */
        private List<String> columns = new ArrayList<>();
        /** Every column the app offered when this was saved: columns added later start with their default. */
        private List<String> known = new ArrayList<>();
    }
}
