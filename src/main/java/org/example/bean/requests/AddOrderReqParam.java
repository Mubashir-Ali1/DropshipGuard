package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class AddOrderReqParam {
    private String clientId;
    /** Give either itemId or itemNumber (the eBay item number of one of the client's items). */
    private String itemId;
    private String itemNumber;
    private String ebayOrderNumber;
    private String buyerName;
    /** Tracking number of the parcel sent to the buyer. Optional; null on update keeps the saved one, "" clears it. */
    private String trackingNumber;
    private Integer quantity;
    /** Total the buyer paid for this line (all units). */
    private BigDecimal salePrice;
    private BigDecimal ebayFees;
    /** What the seller paid to ship. */
    private BigDecimal shippingCost;
    /** Anything else this order cost: packaging, promoted listing fee, VAT, payment fee… Optional, 0 when left out. */
    private BigDecimal otherCharges;
    /** Promoted listing fees. Null on update = keep the saved figure (older pages don't send it); 0 on create. */
    private BigDecimal adFees;
    /** VAT on the sale. Null on update = keep; 0 on create. */
    private BigDecimal vat;
    /** Kept loss of a cancelled order. Null on update = keep; 0 on create. */
    private BigDecimal cancelledLoss;
    /** The listing's variation ("Blue, XL"), create only: the same listing can be in one order twice with different ones. */
    private String itemVariation;
    /** Defaults to the client's currency. */
    private String currencyType;
    /** Defaults to now. */
    private LocalDateTime orderDate;
    /** Create only. Defaults to PENDING; CANCELLED/REFUNDED are not allowed on create. */
    private OrderStatus status;
    private String notes;
}
