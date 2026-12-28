package org.example.Service.capture;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/** What the capture endpoints answer: the panel's state for one order page, and what a save did. */
public final class CaptureViews {

    private CaptureViews() {
    }

    /** Panel states for the whole page (design section 9). */
    public static final String STORE_NOT_LINKED = "STORE_NOT_LINKED";
    public static final String NOT_ALLOWED = "NOT_ALLOWED";
    public static final String WRONG_CURRENCY = "WRONG_CURRENCY";
    public static final String IGNORED = "IGNORED";
    public static final String READY = "READY";

    /** States of one item line. */
    public static final String NEW = "NEW";
    public static final String NEEDS_CHOICE = "NEEDS_CHOICE";
    public static final String SAVED = "SAVED";
    public static final String CHANGED = "CHANGED";
    public static final String MATCH_MANUAL = "MATCH_MANUAL";
    public static final String IN_TRASH = "IN_TRASH";
    public static final String LINE_NOT_ALLOWED = "NOT_ALLOWED";

    public static final String DROPSHIP = "DROPSHIP";
    public static final String STOCK = "STOCK";

    /** Kinds of change: page facts are applied by Update; a refund and a cancellation have their own buttons. */
    public static final String FACT = "FACT";
    public static final String REFUND = "REFUND";
    public static final String CANCEL = "CANCEL";

    public record ClientOption(String id, String name, String currency) {
    }

    /**
     * The order as it would be saved (or the page's figures for an order already saved). productCost is null when the
     * user's role hides item costs. fromPage = field names read from the page (✔); the others are defaults (~).
     */
    public record Proposed(BigDecimal itemPrice, Integer quantity, BigDecimal salePrice, BigDecimal shippingCharged,
                           BigDecimal shippingCost, BigDecimal ebayFees, BigDecimal adFees, BigDecimal vat, BigDecimal productCost,
                           String status, boolean returnOpen, String trackingNumber, String buyer, String country, Set<String> fromPage) {
    }

    public record Change(String field, String label, String from, String to, String kind) {
    }

    /** What the Record refund dialog is filled in with (the seller's part of the refund, for this line). */
    public record RefundProposal(String type, BigDecimal amount, BigDecimal marketplacePaid, BigDecimal feeCredit) {
    }

    /**
     * One item of the order.
     *
     * @param type          DROPSHIP or STOCK; null while the user must choose
     * @param allowedTypes  what the user may choose (NEEDS_CHOICE)
     * @param reason        why this type, e.g. "Matched stock item \"PO Mug\""
     * @param cancelledLoss what a cancelled order still cost (label not voided, fees not credited), editable
     */
    public record LineView(int index, String itemNumber, String title, String variation, int quantity, BigDecimal unitPrice,
                           String state, String type, List<String> allowedTypes, String suggestedType, String reason,
                           String orderId, Long revision, Proposed proposed, List<Change> changes, RefundProposal refund,
                           BigDecimal cancelledLoss, String trashId, String manualOrderId, List<String> warnings) {
    }

    /**
     * The panel for one order page.
     *
     * @param check           OK, MISMATCH (figures don't add up: saved, marked for review) or NO_EARNINGS
     * @param otherClient     the same order number is saved under another client (wrong store link?)
     */
    public record CheckView(String state, String message, String clientId, String clientName, String currency,
                            String check, BigDecimal rebuiltEarnings, BigDecimal pageEarnings, String pageStatus, boolean returnOpen,
                            List<String> unknownFees, List<String> hints, String splitNote, String otherClient,
                            List<LineView> lines, List<ClientOption> linkTo) {
    }

    /** What happened to one line on Save. */
    public record LineResult(int index, boolean ok, String orderId, String type, String message) {
    }

    public record SaveView(List<LineResult> results, CheckView now) {
    }
}
