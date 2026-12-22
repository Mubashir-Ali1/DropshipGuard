package org.example.Service.team;

import org.example.entity.ActivityEntry.Change;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActivityServiceTest {

    @Test
    void diffListsOnlyChangedFieldsInOrder() {
        Map<String, String> before = ActivityService.fields("GBP").money("Sale price", new BigDecimal("26")).text("Buyer", "Ann")
                .text("Notes", "").text("Quantity", 1).map();
        Map<String, String> after = ActivityService.fields("GBP").money("Sale price", new BigDecimal("20.004")).text("Buyer", "Ann")
                .text("Notes", null).text("Quantity", 2).map();
        List<Change> d = ActivityService.diff(before, after);
        assertEquals(2, d.size());
        assertEquals("Sale price", d.get(0).getLabel());
        assertEquals("£26.00", d.get(0).getFrom());
        assertEquals("£20.00", d.get(0).getTo());
        assertEquals("Quantity", d.get(1).getLabel());
    }

    @Test
    void blanksShowAsDash() {
        List<Change> d = ActivityService.diff(Map.of("Tracking", ""), Map.of("Tracking", "AB123"));
        assertEquals("—", d.get(0).getFrom());
        assertTrue(ActivityService.diff(Map.of(), Map.of()).isEmpty());
    }

    @Test
    void money() {
        assertEquals("$5.50", ActivityService.money(new BigDecimal("5.5"), "usd"));
        assertEquals("€0.00", ActivityService.money(BigDecimal.ZERO, "EUR"));
        assertEquals("PKR 10.00", ActivityService.money(BigDecimal.TEN, "PKR"));
        assertEquals("−£3.00", ActivityService.money(new BigDecimal("-3"), "GBP"));
    }
}
