package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.BatchStatus;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * One purchase of stock for an item (batch 1, batch 2, ...).
 * Orders take units from the oldest batch first (FIFO), so each sale carries the cost of the batch it came from.
 */
@Data
@NoArgsConstructor
@Document(collection = "stock_batch")
@CompoundIndex(name = "item_fifo", def = "{'itemId': 1, 'purchaseDate': 1, 'batchNumber': 1}")
public class StockBatch {

    @Id
    private String id;
    @Indexed
    private String clientId;
    private String itemId;
    /** 1, 2, 3 ... per item, assigned automatically. */
    private Integer batchNumber;
    private LocalDate purchaseDate;
    private Integer qtyPurchased;
    /** Units still available to sell. Changed only through atomic updates in StockLedger. */
    private Integer qtyRemaining;
    /** Cost of one unit, in {@link #currencyType}. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal itemCost;
    /** Extra cost for the whole batch (shipping to you, customs, ...). Spread across its units. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal extraCost;
    private String currencyType;
    /** Supplier order number or invoice reference. */
    private String supplierRef;
    private String notes;
    private BatchStatus status;

    // ── set when the batch came from a purchase order (null for batches added directly) ──
    private String purchaseOrderId;
    /** "PO-0003" */
    private String purchaseOrderCode;
    private LocalDate orderDate;
    /** Units ordered from the supplier. qtyPurchased holds the units that arrived and went into stock. */
    private Integer qtyOrdered;
    /** Damaged units that were still sellable; included in qtyPurchased. */
    private Integer qtyDamagedSellable;
    /** Damaged units that were written off (not part of qtyPurchased, never sellable). */
    private Integer qtyDamaged;
    private String damageNote;

    private LocalDateTime createdDate;
    private LocalDateTime updatedDate;
    /** Optimistic lock: protects edits from overwriting concurrent stock deductions. */
    @Version
    private Long version;

    public int qtySold() {
        return safe(qtyPurchased) - safe(qtyRemaining);
    }

    /** Ordered units that never arrived (neither in stock nor written off). Zero for batches without an order. */
    public int qtyShort() {
        if (qtyOrdered == null) {
            return 0;
        }
        return Math.max(0, qtyOrdered - safe(qtyPurchased) - safe(qtyDamaged));
    }

    /** Real cost of one unit: unit cost plus this unit's share of the batch's extra cost. */
    public BigDecimal landedUnitCost() {
        BigDecimal unit = itemCost == null ? BigDecimal.ZERO : itemCost;
        if (extraCost == null || extraCost.signum() == 0 || safe(qtyPurchased) == 0) {
            return unit.setScale(4, RoundingMode.HALF_UP);
        }
        return unit.add(extraCost.divide(BigDecimal.valueOf(qtyPurchased), 4, RoundingMode.HALF_UP))
                .setScale(4, RoundingMode.HALF_UP);
    }

    private static int safe(Integer value) {
        return value == null ? 0 : value;
    }
}
