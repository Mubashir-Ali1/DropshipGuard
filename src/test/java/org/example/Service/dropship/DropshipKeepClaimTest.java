package org.example.Service.dropship;

import org.example.Service.dropship.DropshipDataService.RefundInput;
import org.example.entity.SupplierClaim;
import org.example.enums.RefundType;
import org.example.enums.SupplierClaimStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A member who can't see costs can record the buyer's refund, but the supplier claim stays as it was. */
class DropshipKeepClaimTest {

    private static RefundInput typed() {
        return new RefundInput(RefundType.PARTIAL, new BigDecimal("5"), null, false, null, null, null, LocalDate.of(2026, 12, 1),
                "note", SupplierClaimStatus.RECOVERED, new BigDecimal("999"), LocalDate.of(2026, 12, 2), "mine", 3L);
    }

    @Test
    void theSavedClaimReplacesWhatWasSent() {
        SupplierClaim saved = new SupplierClaim();
        saved.setStatus(SupplierClaimStatus.OPEN);
        saved.setAmount(new BigDecimal("6.50"));
        saved.setDate(LocalDate.of(2026, 11, 30));
        saved.setNote("asked");
        RefundInput in = DropshipDataService.keepClaim(typed(), saved);
        assertEquals(SupplierClaimStatus.OPEN, in.claimStatus());
        assertEquals(new BigDecimal("6.50"), in.claimAmount());
        assertEquals(LocalDate.of(2026, 11, 30), in.claimDate());
        assertEquals("asked", in.claimNote());
        assertEquals(new BigDecimal("5"), in.amount(), "the refund to the buyer is theirs to record");
        assertEquals(3L, in.revision());
    }

    @Test
    void noClaimStaysNone() {
        RefundInput in = DropshipDataService.keepClaim(typed(), null);
        assertNull(in.claimStatus());
        assertNull(in.claimAmount());
        assertEquals(RefundType.PARTIAL, in.type());
    }
}
