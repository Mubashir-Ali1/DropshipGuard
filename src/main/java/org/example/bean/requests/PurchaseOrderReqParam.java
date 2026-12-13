package org.example.bean.requests;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.PurchaseOrderStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Create or edit a purchase order. */
@Data
@NoArgsConstructor
public class PurchaseOrderReqParam {
    /** Required on create; ignored on update. */
    private String clientId;
    private String supplierName;
    private String supplierRef;
    private String supplierContact;
    private String supplierPhone;
    private String supplierEmail;
    private String supplierLink;
    /** Defaults to today. */
    private LocalDate orderDate;
    private LocalDate expectedDate;
    /** Defaults to the client's currency. */
    private String currencyType;
    /** Shipping for the whole order. Optional. */
    private BigDecimal shippingCost;
    private String notes;
    /**
     * Create only: ORDERED (default), IN_TRANSIT, or RECEIVED for stock already in hand
     * (the lines' received quantities then apply, defaulting to the ordered quantity).
     */
    private PurchaseOrderStatus status;
    /** Used when the order is created as RECEIVED or edited after receipt. Defaults to today. */
    private LocalDate receivedDate;
    private List<Line> lines;

    @Data
    @NoArgsConstructor
    public static class Line {
        /** Existing line (edit). Omit for a new line. */
        private String lineId;
        /** An existing item of the client... */
        private String itemId;
        /** ...or a new item created together with the order. */
        private NewItem newItem;
        private Integer qtyOrdered;
        private BigDecimal unitCost;
        /**
         * Low-stock alert level for the line's item (alert when stock is at or below it). Saved on the item.
         * Null leaves an existing item's setting unchanged.
         */
        private Integer lowStockThreshold;
        /** Only for orders that are (being) received. */
        private Integer qtyReceived;
        /** Damaged but sellable: kept in stock. */
        private Integer qtyDamagedSellable;
        /** Damaged and not sellable: written off. */
        private Integer qtyDamaged;
        private String damageNote;
    }

    @Data
    @NoArgsConstructor
    public static class NewItem {
        private String itemTitle;
        private String itemNumber;
        private Integer lowStockThreshold;
    }
}
