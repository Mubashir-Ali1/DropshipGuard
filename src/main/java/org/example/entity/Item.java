package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/**
 * An eBay listing that a client sells. This is the product master only:
 * quantities and costs live in {@link StockBatch}, one document per purchase.
 * The item number is unique per client.
 */
@Data
@NoArgsConstructor
@Document(collection = "item")
public class Item {
    @Id
    private String id;
    @Indexed
    private String clientId;
    private String itemTitle;
    @Indexed
    private String itemNumber;
    /** Currency for this item's costs, e.g. "USD". Defaults to the client's currency. */
    private String currencyType;
    /** Send a LOW_STOCK alert when remaining stock drops to this number. Null = no low-stock alerts. */
    private Integer lowStockThreshold;
    /** What one unit sells for on eBay (optional). Pre-fills new stock orders; never changes costs or past profit. */
    @org.springframework.data.mongodb.core.mapping.Field(targetType = org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128)
    private java.math.BigDecimal sellingPrice;
    /** Postage the seller pays per order when it isn't bought on the marketplace (used when the page shows no label). */
    @org.springframework.data.mongodb.core.mapping.Field(targetType = org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128)
    private java.math.BigDecimal defaultPostage;
    private String supplierName;
    private String supplierEmail;
    private String supplierPhone;
    private String supplierLink;
    private String notes;
    @Indexed
    private LocalDateTime createdDate;
    private LocalDateTime updatedDate;
}
