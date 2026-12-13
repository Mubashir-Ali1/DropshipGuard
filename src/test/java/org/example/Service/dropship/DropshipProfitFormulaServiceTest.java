package org.example.Service.dropship;

import org.example.common.BusinessException;
import org.example.entity.DropshipProfitRules;
import org.example.entity.DropshipProfitRules.ExtraCost;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DropshipProfitFormulaServiceTest {

    private static ExtraCost extra(String label, String type, String value) {
        ExtraCost e = new ExtraCost();
        e.setLabel(label);
        e.setType(type);
        e.setValue(value == null ? null : new BigDecimal(value));
        return e;
    }

    private static DropshipProfitRules with(ExtraCost... extras) {
        DropshipProfitRules r = new DropshipProfitRules();
        r.setExtraCosts(new ArrayList<>(List.of(extras)));
        return r;
    }

    private static String error(DropshipProfitRules r) {
        return assertThrows(BusinessException.class, () -> DropshipProfitFormulaService.normalize(r)).getMessage();
    }

    @Test
    void defaultsAreRecognisedAfterARoundTrip() {
        DropshipProfitRules r = DropshipProfitFormulaService.normalize(new DropshipProfitRules());
        assertTrue(DropshipProfitFormulaService.isDefault(r));
        assertTrue(r.getDeduct().isOtherCharges());
        assertFalse(r.getRefundLosses().isEbayFees());
    }

    @Test
    void extraCostsAreCleanedAndGivenIds() {
        DropshipProfitRules r = DropshipProfitFormulaService.normalize(with(
                extra("  Promoted\tlisting  ", DropshipProfitRules.PERCENT, "5"),
                extra("Packaging", DropshipProfitRules.PER_ORDER, "0.405")));
        assertEquals("Promoted listing", r.getExtraCosts().get(0).getLabel());
        assertEquals(new BigDecimal("5.00"), r.getExtraCosts().get(0).getValue());
        assertEquals(new BigDecimal("0.41"), r.getExtraCosts().get(1).getValue());
        assertNotNull(r.getExtraCosts().get(0).getId());
        assertNotEquals(r.getExtraCosts().get(0).getId(), r.getExtraCosts().get(1).getId());
        assertFalse(DropshipProfitFormulaService.isDefault(r));
    }

    @Test
    void badExtraCostsAreRefusedWithAClearMessage() {
        assertTrue(error(with(extra(" ", DropshipProfitRules.PERCENT, "5"))).contains("needs a name"));
        assertTrue(error(with(extra("Ads", "weekly", "5"))).contains("how \"Ads\" is charged"));
        assertTrue(error(with(extra("Ads", DropshipProfitRules.PERCENT, "0"))).contains("above 0"));
        assertTrue(error(with(extra("Ads", DropshipProfitRules.PERCENT, null))).contains("above 0"));
        assertTrue(error(with(extra("Ads", DropshipProfitRules.PERCENT, "101"))).contains("100%"));
        assertTrue(error(with(extra("Box", DropshipProfitRules.PER_UNIT, "100001"))).contains("too high"));
        assertTrue(error(with(extra("Ads", DropshipProfitRules.PERCENT, "2"), extra("ads", DropshipProfitRules.PER_ORDER, "1"))).contains("Two extra costs"));
        assertTrue(error(with(extra("x".repeat(41), DropshipProfitRules.PER_ORDER, "1"))).contains("under 40"));
        ExtraCost[] six = new ExtraCost[6];
        for (int i = 0; i < 6; i++) {
            six[i] = extra("Cost " + i, DropshipProfitRules.PER_ORDER, "1");
        }
        assertTrue(error(with(six)).contains("at most 5"));
    }

    @Test
    void aRefundCanOnlyLoseCostsTheFormulaSubtracts() {
        DropshipProfitRules in = new DropshipProfitRules();
        in.getDeduct().setShippingCost(false);
        in.getRefundLosses().setShippingCost(true);
        in.getRefundLosses().setEbayFees(true);
        in.getRefundLosses().setExtraCosts(true);
        DropshipProfitRules r = DropshipProfitFormulaService.normalize(in);
        assertFalse(r.getRefundLosses().isShippingCost());
        assertTrue(r.getRefundLosses().isEbayFees());
        assertFalse(r.getRefundLosses().isExtraCosts(), "no extra costs to lose");
    }

    @Test
    void missingPartsFallBackToDefaults() {
        DropshipProfitRules in = new DropshipProfitRules();
        in.setDeduct(null);
        in.setRefundLosses(null);
        in.setExtraCosts(null);
        assertTrue(DropshipProfitFormulaService.isDefault(DropshipProfitFormulaService.normalize(in)));
    }
}
