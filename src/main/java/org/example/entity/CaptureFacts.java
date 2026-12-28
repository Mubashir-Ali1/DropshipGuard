package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;

/**
 * The marketplace's figures for one order line as the extension last read them (after splitting a multi-item order).
 * Kept so the next reading can say what changed ("Label £3.38 added"). Never used for profit.
 */
@Data
@NoArgsConstructor
public class CaptureFacts {
    /** Status read from the page: Pending, Dispatched, Delivered, Refunded or Cancelled. */
    private String status;
    private String trackingNumber;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal fees;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal adFees;
    /** Postage label bought on the marketplace; null when the page had none. */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal postageLabel;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal refundToBuyer;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal refundMarketplacePaid;
    private boolean cancelled;
    private boolean returnOpen;
}
