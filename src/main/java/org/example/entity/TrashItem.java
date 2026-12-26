package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

import java.time.Instant;

/**
 * Something deleted from a VA's workspace (a dropshipping order, a stock order or a purchase), kept 30 days so the
 * VA can bring it back. {@code data} is the deleted record as it was stored.
 */
@Data
@NoArgsConstructor
@org.springframework.data.mongodb.core.mapping.Document(collection = "trash")
public class TrashItem {
    public static final String DROP_ORDER = "DROP_ORDER";
    public static final String STOCK_ORDER = "STOCK_ORDER";
    public static final String PURCHASE = "PURCHASE";
    /** A dropshipping product with the orders that went with it. */
    public static final String DROP_PRODUCT = "DROP_PRODUCT";

    @Id
    private String id;
    private String vaId;
    private String kind;
    private String clientId;
    private String clientName;
    /** "Order 12-345", "Purchase PO-0003". */
    private String label;
    /** "Desk Lamp · 2 × £20.00". */
    private String detail;
    private String deletedBy;
    private String deletedByName;
    private Instant deletedAt;
    /** Deleted for good after this. */
    private Instant expiresAt;
    /** The record as it was (same shape as in its own collection). */
    private org.bson.Document data;

    /** What a deleted dropshipping product leaves in the Trash: the product and its orders. */
    @Data
    @NoArgsConstructor
    public static class ProductBundle {
        private DropshipProduct product;
        private java.util.List<DropshipOrder> orders = new java.util.ArrayList<>();
    }
}
