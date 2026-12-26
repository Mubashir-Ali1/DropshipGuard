package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.PurchaseOrderStatus;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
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
 * One order placed with a supplier, covering one or more items, with a single shipping cost.
 * Shipping is split equally over every good unit received, so each unit carries the same share.
 * Each line becomes a {@link StockBatch} when the order is received.
 */
@Data
@NoArgsConstructor
@Document(collection = "purchase_order")
public class PurchaseOrder {
    @Id
    private String id;
    @Indexed
    private String clientId;
    /** 1, 2, 3 ... per client. */
    private Integer poNumber;
    /** "PO-0001" */
    private String code;
    private String supplierName;
    /** Supplier's order or invoice number (e.g. the AliExpress order id). */
    private String supplierRef;
    // ── supplier contact, as known at the time of this purchase ──
    /** Person you deal with at the supplier. */
    private String supplierContact;
    private String supplierPhone;
    private String supplierEmail;
    /** Store page or website. */
    private String supplierLink;
    private LocalDate orderDate;
    private LocalDate expectedDate;
    private LocalDate receivedDate;
    private String currencyType;
    /** Shipping for the whole order. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal shippingCost;
    private PurchaseOrderStatus status;
    private List<PurchaseStatusChange> statusHistory = new ArrayList<>();
    private List<PurchaseOrderLine> lines = new ArrayList<>();
    private String notes;
    private LocalDateTime createdDate;
    private LocalDateTime updatedDate;
    @Version
    private Long version;
}
