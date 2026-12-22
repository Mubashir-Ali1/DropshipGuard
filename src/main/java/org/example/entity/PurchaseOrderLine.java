package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** One item on a purchase order. On receipt it becomes one stock batch of that item. */
@Data
@NoArgsConstructor
public class PurchaseOrderLine {
    /** Stable id inside the order, so edits and receipts can refer to a line. */
    private String lineId;
    private String itemId;
    /** Snapshot, so the order still reads correctly if the item is renamed later. */
    private String itemTitle;
    private String itemNumber;
    private Integer qtyOrdered;
    /** Cost of one unit, in the order's currency. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal unitCost;

    // ── filled when the order is received ──
    /** Good units that arrived and can be sold. */
    private Integer qtyReceived;
    /** Units that arrived damaged but can still be sold; they go into the same batch as the good units. */
    private Integer qtyDamagedSellable;
    /** Units that arrived damaged and cannot be sold; written off, never in stock. */
    private Integer qtyDamaged;
    private String damageNote;
    /** The batch created from this line (null until received, or when nothing sellable arrived). */
    private String batchId;
    private Integer batchNumber;
}
