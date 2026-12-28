package org.example.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * One dropshipping eBay order of a client. Field names match what the pages use (DailyOrder in
 * dropship-orders.model.ts). itemNumber / itemTitle / aliexpressUrl / sourcingType are copied from the product so
 * the order still reads right if the product is deleted later.
 */
@Data
@NoArgsConstructor
@Document(collection = "dropship_orders")
public class DropshipOrder {

    @Id
    private String id;
    private String clientId;
    /** When the order was placed (the day the user picked, as a point in time). */
    private Instant date;
    private String orderNumber;
    /** orderNumber without spaces, lower case: one order per number per client. */
    @JsonIgnore
    private String orderKey;
    /**
     * Which line of the order this is: the product id, plus the variation when the same listing is in the order twice.
     * client + orderKey + lineKey is unique (an order with several items has one line per item).
     */
    @JsonIgnore
    private String lineKey;
    /** The product's id. */
    private String itemId;
    private String itemNumber;
    private String itemTitle;
    /** The listing's variation ("Blue, XL"), when the marketplace shows one. */
    private String itemVariation;
    /** Per item. */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal itemPrice;
    private Integer quantity;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal shippingCharged;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal shippingCost;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal ebayFees;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal otherCharges;
    /** Promoted listing fees charged on this order (null on orders saved before the field existed = 0). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal adFees;
    /** VAT the client owes on this sale (from the client's VAT setting; null = 0). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal vat;
    /** Cancelled order: the costs that weren't recovered and that the user kept as a loss (null = 0). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal cancelledLoss;
    /** The buyer opened a return (badge only: money doesn't change until a refund). Null = no open return. */
    private Instant returnOpenAt;
    /** Item cost for the whole order (unit cost × quantity). */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.DROP_COSTS)
    private BigDecimal productCost;
    private String buyer;
    /** Parcel tracking number, optional ("" when none). */
    private String trackingNumber;
    private String country;
    /** Pending, Ordered, Dispatched, Delivered, Refunded or Cancelled. */
    private String status;
    /** Money given back to the buyer, when recorded with details (null = none, or an older "Refunded" without details). */
    private DropshipRefund refund;
    /** Money asked back from the supplier (null = no claim). */
    private SupplierClaim supplierClaim;
    /** The status before a full refund marked the order Refunded: it goes back to it when the refund is removed. */
    private String statusBeforeRefund;
    private String notes;
    /** dropship, or stock for products recorded before stock moved to the Stock orders page. */
    private String sourcingType;
    private String supplierName;
    private String supplierEmail;
    private String supplierPhone;
    private String supplierLink;
    private String aliexpressUrl;
    /** Saved from the order capture extension (null when typed in the app). */
    private CaptureInfo capture;
    private Instant createdAt;
    private String createdBy;
    private Instant updatedAt;
    private String updatedBy;
    /** Goes up on every save; an edit made from an older revision is refused (changed on another computer). */
    @Version
    private Long revision;

    /**
     * Profit with the client's formula, worked out here only for team members who can't see costs (their page can't
     * work it out without the item cost). Never saved.
     */
    @org.springframework.data.annotation.Transient
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal profit;
}
