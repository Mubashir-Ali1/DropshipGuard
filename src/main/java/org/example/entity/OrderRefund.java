package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.RefundType;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * Money given back to the buyer and, when the parcel came back, what happened to the units.
 * Embedded in {@link SalesOrder}. Profit uses it: sale minus refund, cost of units that did not go back
 * into stock, eBay fees minus fee credit, shipping plus return label.
 */
@Data
@NoArgsConstructor
public class OrderRefund {
    private RefundType type;
    /** What was given back to the buyer (all units). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal amount;
    /** True when the buyer sent the item back. */
    private boolean itemReturned;
    private Integer qtyReturned = 0;
    /** Units put back into stock (returned in good shape, or never shipped). */
    private Integer qtyRestocked = 0;
    /** Returned units too damaged to sell again. Their cost stays a loss. */
    private Integer qtyWrittenOff = 0;
    /** Batches the restocked units went back to (cost per unit is kept so profit stays right). */
    private List<BatchAllocation> restocked = new ArrayList<>();
    /** Cost of the restocked units: recovered, so it no longer counts against profit. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal restockedCost;
    /** Return label the seller paid for (zero if the buyer paid). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal returnShippingCost;
    /** Part of the eBay fees that eBay gave back after the refund. */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal ebayFeeCredit;
    private LocalDate refundDate;
    private String note;
    /** True when the record was made automatically for an order refunded before refunds were tracked. */
    private boolean autoFilled;
    private LocalDateTime recordedAt;
    private LocalDateTime updatedAt;

    public int restockedQty() {
        return qtyRestocked == null ? 0 : qtyRestocked;
    }
}
