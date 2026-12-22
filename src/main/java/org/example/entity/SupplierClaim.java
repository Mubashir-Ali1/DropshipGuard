package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.SupplierClaimStatus;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * Money asked back from the supplier (e.g. an AliExpress dispute) for a dropshipping order. Embedded in
 * {@link DropshipOrder}. Only a RECOVERED claim adds its amount back to the order's profit.
 */
@Data
@NoArgsConstructor
public class SupplierClaim {
    private SupplierClaimStatus status;
    /** RECOVERED: what the supplier gave back. OPEN: what you expect (optional, not counted yet). REJECTED: 0. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.DROP_COSTS)
    private BigDecimal amount;
    /** When the claim was opened (OPEN / REJECTED) or the money came back (RECOVERED). */
    private LocalDate date;
    /** e.g. the AliExpress dispute number. */
    private String note;
    private Instant updatedAt;
}
