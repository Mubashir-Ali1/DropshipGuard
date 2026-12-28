package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.OrderStatus;
import org.example.enums.ReturnReason;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * One eBay order line (one item) recorded for a client.
 * Creating it takes stock from the item's batches (FIFO); cancelling or refunding it puts the stock back.
 */
@Data
@NoArgsConstructor
@Document(collection = "sales_order")
public class SalesOrder {

    @Id
    private String id;
    @Indexed
    private String clientId;
    @Indexed
    private String itemId;
    /** Snapshot of the item when the order was taken. */
    private String itemNumber;
    private String itemTitle;
    private String ebayOrderNumber;
    /** The listing's variation ("Blue, XL"), when the marketplace shows one. */
    private String itemVariation;
    /** Variation lower case, "" when none: client + order number + item + this is unique. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String variationKey;
    private String buyerName;
    /** Tracking number of the parcel sent to the buyer, optional. */
    private String trackingNumber;
    private Integer quantity;

    /** Total the buyer paid for this line (all units). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal salePrice;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal ebayFees;
    /** What the seller paid to ship this order. */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal shippingCost;
    /** Anything else this order cost (packaging, promoted listing fee, VAT…), typed by the user. */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal otherCharges;
    /** Promoted listing fees charged on this order (null on orders saved before the field existed = 0). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal adFees;
    /** VAT the client owes on this sale (from the client's VAT setting; null = 0). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal vat;
    /** Cancelled order: the costs that weren't recovered and that the user kept as a loss (null = 0). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal cancelledLoss;
    private String currencyType;

    private OrderStatus status;
    private List<OrderStatusChange> statusHistory = new ArrayList<>();
    @Indexed
    private LocalDateTime orderDate;

    /** Batches the units came from (FIFO). */
    private List<BatchAllocation> allocations = new ArrayList<>();
    /** Units sold without stock. Filled automatically when a new batch is added. */
    private Integer shortageQty = 0;
    /** True once a cancel/refund has returned the allocated units to their batches. */
    private boolean stockReleased;

    /** Cost of goods for all units: real batch costs plus an estimate for any shortage units. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal costOfGoods;
    /** Result of the client's profit formula. Null when the formula could not be evaluated. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal netProfit;
    /** True while part of the cost is estimated because the order is short of stock. */
    private boolean profitEstimated;
    /**
     * Other charges + the formula's extra costs that this order's profit subtracts (0 when the formula leaves them out).
     * Lets the dashboards show "Other costs" next to fees, shipping and item cost.
     */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal otherCosts;
    @OnlyWith(Perm.PROFIT_FORMULA)
    private String profitFormulaUsed;
    @OnlyWith(Perm.PROFIT_FORMULA)
    private String profitError;

    /** Money given back to the buyer (full or partial) and what came back. Null when there was no refund. */
    private OrderRefund refund;
    /** Why the buyer asked for a return / refund. */
    private ReturnReason returnReason;
    /** Tracking number of the parcel the buyer sent back. */
    private String returnTrackingNumber;
    private LocalDateTime returnRequestedAt;

    private String notes;
    /** Saved from the order capture extension (null when typed in the app). */
    private CaptureInfo capture;
    private LocalDateTime createdDate;
    /** Who added it (user id); missing on orders added before this was recorded. */
    private String createdBy;
    private LocalDateTime updatedDate;
    @Version
    private Long version;

    public int allocatedQty() {
        return allocations == null ? 0 : allocations.stream().mapToInt(a -> a.getQty() == null ? 0 : a.getQty()).sum();
    }

    /** Order still holds (or is waiting for) stock. */
    public boolean isActive() {
        return status != null && !status.isTerminal();
    }

    /** What the seller kept from the buyer: sale price minus any refund. */
    public BigDecimal netRevenue() {
        BigDecimal sale = salePrice == null ? BigDecimal.ZERO : salePrice;
        if (refund == null || refund.getAmount() == null) {
            return sale;
        }
        return sale.subtract(refund.getAmount()).max(BigDecimal.ZERO);
    }

    /** Money that went out because of the refund: amount given back plus the return label. */
    public BigDecimal refundOutlay() {
        if (refund == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal a = refund.getAmount() == null ? BigDecimal.ZERO : refund.getAmount();
        BigDecimal l = refund.getReturnShippingCost() == null ? BigDecimal.ZERO : refund.getReturnShippingCost();
        return a.add(l);
    }
}
