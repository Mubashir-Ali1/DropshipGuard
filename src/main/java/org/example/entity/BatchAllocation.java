package org.example.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** Units an order took from one batch, and what one of those units cost. Embedded in {@link SalesOrder}. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BatchAllocation {
    private String batchId;
    private Integer batchNumber;
    private Integer qty;
    /** Landed cost of one unit from this batch at the time of the sale (updated if the batch cost is corrected). */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal unitCost;
}
