package org.example.Service.capture;

import org.example.Service.capture.CaptureReading.ItemLine;
import org.example.Service.capture.CaptureReading.MoneyLine;
import org.example.Service.capture.CaptureRules.Check;
import org.example.Service.capture.CaptureRules.Figures;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.example.Service.capture.CaptureReading.BUYER_PAID;
import static org.example.Service.capture.CaptureReading.COLLECTED;
import static org.example.Service.capture.CaptureReading.EARNED;
import static org.example.Service.capture.CaptureReading.SELLING_COSTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The worked examples of the design (section 5.4), taken from real order pages. */
class CaptureRulesTest {

    private static BigDecimal m(String v) {
        return new BigDecimal(v);
    }

    private static MoneyLine l(String box, String name, String amount) {
        return new MoneyLine(box, name, m(amount));
    }

    @Test
    void normalOrderWithAnAdFeeAndNoLabel() {
        Figures f = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Subtotal", "5.60"), l(BUYER_PAID, "Buyer Protection fee", "0.49"), l(BUYER_PAID, "Order total", "6.09"),
                l(COLLECTED, "Buyer Protection fee", "0.49"),
                l(EARNED, "Order total", "6.09"), l(EARNED, "eBay collected from buyer", "-0.49"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(SELLING_COSTS, "Ad fee general", "-0.67"),
                l(EARNED, "Order earnings", "4.93")));
        assertEquals(m("5.60"), f.subtotal());
        assertEquals(m("0.00"), f.sellerPostage());
        assertEquals(m("0.49"), f.collected());
        assertEquals(m("0.67"), f.adFees());
        assertEquals(m("0.00"), f.fees());
        assertNull(f.postageLabel());
        assertEquals(Check.OK, CaptureRules.check(f));
        assertTrue(f.unknownFees().isEmpty());
    }

    @Test
    void marketplaceLabelAndAdFee() {
        Figures f = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Subtotal", "11.50"), l(BUYER_PAID, "Buyer Protection fee", "0.90"), l(BUYER_PAID, "Order total", "12.40"),
                l(COLLECTED, "Buyer Protection fee", "0.90"),
                l(EARNED, "Order total", "12.40"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(SELLING_COSTS, "Postage label", "-3.38"), l(SELLING_COSTS, "Ad fee general", "-1.66"),
                l(EARNED, "Order earnings", "6.46")));
        assertEquals(m("3.38"), f.postageLabel());
        assertEquals(m("1.66"), f.adFees());
        assertEquals(Check.OK, CaptureRules.check(f));
    }

    @Test
    void returnOpenNothingRefundedYet() {
        Figures f = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Subtotal", "10.99"), l(BUYER_PAID, "Order total", "11.86"), l(COLLECTED, "Buyer Protection fee", "0.87"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(SELLING_COSTS, "Ad fee general", "2.72"), l(EARNED, "Order earnings", "8.27")));
        assertEquals(Check.OK, CaptureRules.check(f));
        CaptureRules.PageStatus s = CaptureRules.status(List.of("Dispatched"), List.of("Buyer started a return"), f);
        assertEquals(CaptureRules.DISPATCHED, s.status());
        assertTrue(s.returnOpen());
    }

    @Test
    void fullRefundWithMarketplaceHandledPostageAndVat() {
        Figures f = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Subtotal", "9.99"), l(BUYER_PAID, "Postage", "1.56"), l(BUYER_PAID, "Buyer Protection fee", "0.85"),
                l(BUYER_PAID, "VAT*", "2.55"), l(BUYER_PAID, "Refund", "-14.95"), l(BUYER_PAID, "Order total", "0.00"),
                l(COLLECTED, "Buyer Protection fee", "0.85"), l(COLLECTED, "VAT*", "2.55"),
                l(EARNED, "Order total", "0.00"), l(EARNED, "Refund (eBay paid)", "3.40"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(EARNED, "Order earnings", "0.00")));
        assertEquals(m("3.40"), f.collected());
        assertEquals(m("14.95"), f.refundToBuyer());
        assertEquals(m("11.55"), f.sellerRefund());
        assertEquals(Check.OK, CaptureRules.check(f));
        assertTrue(CaptureRules.fullRefund(f));
        assertEquals(CaptureRules.REFUNDED, CaptureRules.status(List.of("Delivered"), List.of(), f).status());
    }

    @Test
    void postageTheMarketplaceCollectedIsNotIncome() {
        Figures f = CaptureRules.figures(List.of(l(BUYER_PAID, "Subtotal", "9.99"), l(BUYER_PAID, "Postage*", "1.56"),
                l(COLLECTED, "Postage*", "1.56")));
        assertEquals(m("0.00"), f.sellerPostage());
        Figures own = CaptureRules.figures(List.of(l(BUYER_PAID, "Subtotal", "9.99"), l(BUYER_PAID, "Postage", "1.56")));
        assertEquals(m("1.56"), own.sellerPostage());
        assertEquals(m("11.55"), own.sellerGross());
    }

    @Test
    void cancelledWithTheLabelNotVoidedThenVoided() {
        Figures kept = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Subtotal", "11.50"), l(BUYER_PAID, "Order cancelled", "-12.40"), l(BUYER_PAID, "Order total", "0.00"),
                l(COLLECTED, "Buyer Protection fee", "0.90"), l(EARNED, "Refund (eBay paid)", "0.90"),
                l(SELLING_COSTS, "Ad fee general", "0.00"), l(SELLING_COSTS, "Postage label", "-3.38"), l(EARNED, "Order earnings", "-3.38")));
        assertTrue(kept.cancelled());
        assertEquals(Check.OK, CaptureRules.check(kept));
        assertEquals(CaptureRules.CANCELLED, CaptureRules.status(List.of("Order complete"), List.of(), kept).status());
        assertFalse(CaptureRules.status(List.of(), List.of("Buyer started a return"), kept).returnOpen());

        Figures voided = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Order cancelled", "-12.40"), l(BUYER_PAID, "Order total", "0.00"), l(COLLECTED, "Buyer Protection fee", "0.90"),
                l(EARNED, "Refund (eBay paid)", "0.90"), l(SELLING_COSTS, "Postage label", "0.00"), l(EARNED, "Order earnings", "0.00")));
        assertEquals(Check.OK, CaptureRules.check(voided));
        assertEquals(m("0.00"), voided.postageLabel());
    }

    @Test
    void figuresThatDontAddUpAreFlagged() {
        Figures f = CaptureRules.figures(List.of(l(BUYER_PAID, "Order total", "10.00"), l(SELLING_COSTS, "Transaction fees", "1.00"),
                l(EARNED, "Order earnings", "8.50")));
        assertEquals(Check.MISMATCH, CaptureRules.check(f));
        assertEquals(Check.NO_EARNINGS, CaptureRules.check(CaptureRules.figures(List.of(l(BUYER_PAID, "Order total", "10.00")))));
    }

    @Test
    void anUnknownFeeNameIsAFeeAndFlagged() {
        Figures f = CaptureRules.figures(List.of(l(SELLING_COSTS, "Transaction fees", "1.20"), l(SELLING_COSTS, "Charity donation fee", "0.30")));
        assertEquals(m("1.50"), f.fees());
        assertEquals(List.of("Charity donation fee"), f.unknownFees());
    }

    @Test
    void statusMovesWithThePage() {
        Figures none = CaptureRules.figures(List.of());
        assertEquals(CaptureRules.PENDING, CaptureRules.status(List.of("Dispatch by 12 Dec"), List.of(), none).status());
        assertEquals(CaptureRules.DISPATCHED, CaptureRules.status(List.of("Dispatched", "Royal Mail"), List.of(), none).status());
        assertEquals(CaptureRules.DELIVERED, CaptureRules.status(List.of("Dispatched", "Delivered 14 Dec"), List.of(), none).status());
        assertTrue(CaptureRules.rank(CaptureRules.DELIVERED) > CaptureRules.rank("Ordered"));
    }

    @Test
    void costsAreSplitByPriceAndAddUpExactly() {
        List<ItemLine> items = List.of(new ItemLine("1", "A", null, 1, m("10.00"), null), new ItemLine("2", "B", null, 1, m("5.00"), null));
        assertEquals(List.of(m("2.00"), m("1.00")), CaptureRules.split(m("3.00"), CaptureRules.weights(items)));
        List<BigDecimal> thirds = CaptureRules.split(m("1.00"), List.of(m("1"), m("1"), m("1")));
        assertEquals(m("1.00"), thirds.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        assertEquals(List.of(m("0.34"), m("0.33"), m("0.33")), thirds);
        List<BigDecimal> qty = CaptureRules.weights(List.of(new ItemLine("1", "A", null, 3, m("2.00"), null), new ItemLine("2", "B", null, 1, m("6.00"), null)));
        assertEquals(List.of(m("0.50"), m("0.50")), CaptureRules.split(m("1.00"), qty));
        assertEquals(List.of(m("0.50"), m("0.50")), CaptureRules.split(m("1.00"), new ArrayList<>(List.of(BigDecimal.ZERO, BigDecimal.ZERO))));
    }

    // ---------------------------------------------------------------- what the extension sends

    /**
     * The extension also sends each group's own row ("…collected from buyer" and the "Selling costs" total), exactly as
     * browser-extension/test/fixtures read them. The sum must still add up, with nothing counted twice.
     */
    @Test
    void theExtensionsLinesWithGroupRowsAddUp() {
        Figures label = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Subtotal", "11.5"), l(BUYER_PAID, "Buyer Protection fee", "0.9"), l(BUYER_PAID, "Order total", "12.4"),
                l(EARNED, "Order total", "12.4"), l(EARNED, "eBay collected from buyer", "-0.9"), l(COLLECTED, "Buyer Protection fee", "0.9"),
                l(SELLING_COSTS, "Selling costs", "-5.04"), l(SELLING_COSTS, "Transaction fees", "0"), l(SELLING_COSTS, "Postage label", "-3.38"),
                l(SELLING_COSTS, "Ad fee general", "-1.66"), l(EARNED, "Order earnings", "6.46")));
        assertEquals(Check.OK, CaptureRules.check(label));
        assertEquals(0, m("0.90").compareTo(label.collected()));
        assertEquals(0, m("3.38").compareTo(label.postageLabel()));
        assertTrue(label.unknownFees().isEmpty());

        Figures cancelled = CaptureRules.figures(List.of(
                l(BUYER_PAID, "Subtotal", "11.5"), l(BUYER_PAID, "Buyer Protection fee", "0.9"), l(BUYER_PAID, "Order total", "12.4"),
                l(BUYER_PAID, "Order cancelled", "-12.4"), l(EARNED, "Order total", "0"), l(EARNED, "eBay collected from buyer", "-0.9"),
                l(COLLECTED, "Buyer Protection fee", "0.9"), l(EARNED, "Refund (eBay paid)", "0.9"), l(SELLING_COSTS, "Selling costs", "-3.38"),
                l(SELLING_COSTS, "Postage label", "-3.38"), l(EARNED, "Order earnings", "-3.38")));
        assertTrue(cancelled.cancelled());
        assertEquals(Check.OK, CaptureRules.check(cancelled));

        // the group closed on the page: only its row came, so the collected amount comes from the row
        Figures closed = CaptureRules.figures(List.of(l(EARNED, "Order total", "6.09"), l(EARNED, "eBay collected from buyer", "-0.49"),
                l(SELLING_COSTS, "Selling costs", "-0.67"), l(SELLING_COSTS, "Ad fee standard", "-0.67"), l(EARNED, "Order earnings", "4.93")));
        assertEquals(0, m("0.49").compareTo(closed.collected()));
        assertEquals(Check.OK, CaptureRules.check(closed));
    }
}
