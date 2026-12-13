package org.example.Service.clientsheet;

import org.example.common.BusinessException;
import org.example.entity.ClientSheetLayout;
import org.example.entity.ClientSheetLayout.Sheet;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClientSheetServiceTest {

    private static Sheet sheet(String key, boolean on, String name, String... cols) {
        Sheet s = new Sheet();
        s.setKey(key);
        s.setOn(on);
        s.setName(name);
        s.setColumns(new ArrayList<>(Arrays.asList(cols)));
        s.setKnown(new ArrayList<>(Arrays.asList(cols)));
        return s;
    }

    private static ClientSheetLayout layout(Sheet... sheets) {
        ClientSheetLayout l = new ClientSheetLayout();
        l.setSheets(new ArrayList<>(List.of(sheets)));
        return l;
    }

    private static String error(ClientSheetLayout l) {
        return assertThrows(BusinessException.class, () -> ClientSheetService.normalize(l)).getMessage();
    }

    @Test
    void cleansNamesAndColumnsKeepingTheirOrder() {
        ClientSheetLayout l = layout(sheet("orders", true, "  My   orders ", "date", " orderNo ", "date", "profit"),
                sheet("summary", false, "  ", "profit"));
        l.setPeriod(" LAST_MONTH ");
        ClientSheetLayout out = ClientSheetService.normalize(l);
        assertEquals("last_month", out.getPeriod());
        assertEquals("My orders", out.getSheets().get(0).getName());
        assertEquals(List.of("date", "orderNo", "profit"), out.getSheets().get(0).getColumns());
        assertNull(out.getSheets().get(1).getName(), "blank name = the usual name");
        assertNull(out.getFrom());
    }

    @Test
    void customPeriodNeedsBothDatesInOrder() {
        ClientSheetLayout l = layout(sheet("orders", true, null, "date"));
        l.setPeriod("custom");
        assertTrue(error(l).contains("both dates"));
        l.setFrom(LocalDate.of(2026, 5, 10));
        l.setTo(LocalDate.of(2026, 5, 1));
        assertTrue(error(l).contains("ends before it starts"));
        l.setTo(LocalDate.of(2040, 1, 1));
        assertTrue(error(l).contains("at most"));
        l.setTo(LocalDate.of(2026, 6, 1));
        ClientSheetLayout out = ClientSheetService.normalize(l);
        assertEquals(LocalDate.of(2026, 5, 10), out.getFrom());
    }

    @Test
    void refusesWhatExcelOrTheAppCantUse() {
        assertTrue(error(null).contains("Send the sheet layout"));
        assertTrue(error(layout()).contains("no sheets"));
        assertTrue(error(layout(sheet("orders", false, null, "date"))).contains("at least one sheet"));
        assertTrue(error(layout(sheet("orders", true, null))).contains("at least one column"));
        assertTrue(error(layout(sheet("orders", true, "a/b", "date"))).contains("can't contain"));
        assertTrue(error(layout(sheet("orders", true, "x".repeat(32), "date"))).contains("31"));
        assertTrue(error(layout(sheet("orders", true, "'quoted", "date"))).contains("apostrophe"));
        assertTrue(error(layout(sheet("orders", true, "Same", "date"), sheet("stock", true, "same", "date"))).contains("Two sheets"));
        assertTrue(error(layout(sheet("orders", true, null, "date"), sheet("orders", true, null, "date"))).contains("twice"));
        assertTrue(error(layout(sheet("bad key!", true, null, "date"))).contains("doesn't know"));
        assertTrue(error(layout(sheet("orders", true, null, "<script>"))).contains("doesn't know"));
        ClientSheetLayout p = layout(sheet("orders", true, null, "date"));
        p.setPeriod("weekly");
        assertTrue(error(p).contains("Pick a period"));
    }

    @Test
    void limitsSheetsAndColumns() {
        Sheet[] many = new Sheet[ClientSheetService.MAX_SHEETS + 1];
        for (int i = 0; i < many.length; i++) many[i] = sheet("s" + i, true, null, "a");
        assertTrue(error(layout(many)).contains("at most " + ClientSheetService.MAX_SHEETS));
        String[] cols = new String[ClientSheetService.MAX_COLUMNS + 1];
        for (int i = 0; i < cols.length; i++) cols[i] = "c" + i;
        assertTrue(error(layout(sheet("orders", true, null, cols))).contains("at most " + ClientSheetService.MAX_COLUMNS));
    }

    @Test
    void ownerKeysKeepClientsAndUsersApart() {
        assertEquals("client:abc", ClientSheetService.clientKey("abc"));
        assertEquals("user:abc", ClientSheetService.userKey("abc"));
    }
}
