package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class AddItemReqParam {
    private String clientId;
    private String itemTitle;
    private String itemNumber;
    /** Defaults to the client's currency. */
    private String currencyType;
    /** Alert when remaining stock drops to this number. Optional. */
    private Integer lowStockThreshold;
    /** Selling price of one unit (optional). */
    private BigDecimal sellingPrice;
    /** Postage per order when not bought on the marketplace (optional; null on update = keep). */
    private BigDecimal defaultPostage;
    private String supplierName;
    private String supplierEmail;
    private String supplierPhone;
    private String supplierLink;
    private String notes;

    /*
     * Optional first batch, only used on create (kept so the existing "add stock item" form keeps working).
     * When itemQty > 0, batch 1 is created with these values. Later purchases go through the batch API.
     */
    private BigDecimal itemCost;
    private Integer itemQty;
    private BigDecimal extraCost;
    private LocalDate purchaseDate;
}
