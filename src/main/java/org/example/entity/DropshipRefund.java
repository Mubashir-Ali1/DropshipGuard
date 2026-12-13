package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.RefundType;
import org.example.enums.ReturnReason;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Money given back to the buyer of a dropshipping order. Embedded in {@link DropshipOrder}.
 * A full refund marks the order Refunded; a partial one leaves its status alone (the buyer keeps the item).
 * Profit then counts the real figures (sale minus refund, eBay fees minus the credit, plus the return label) instead of
 * the client's "refund losses" ticks, which only apply to orders marked Refunded without these details.
 */
@Data
@NoArgsConstructor
public class DropshipRefund {
    private RefundType type;
    /** What went back to the buyer. A full refund is the whole order amount (price × qty + shipping charged). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal amount;
    private ReturnReason reason;
    /** The buyer sent the item back (to you or to the supplier). */
    private boolean itemReturned;
    private String returnTrackingNumber;
    /** Return label you paid for (0 when the buyer paid or nothing came back). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal returnShippingCost;
    /** Part of the eBay fee that eBay gave back after the refund. */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal ebayFeeCredit;
    private LocalDate refundDate;
    private String note;
    private Instant recordedAt;
    private Instant updatedAt;
}
