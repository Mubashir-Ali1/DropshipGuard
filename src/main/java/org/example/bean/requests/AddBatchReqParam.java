package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class AddBatchReqParam {
    /** Required on create; ignored on update. */
    private String itemId;
    private Integer qtyPurchased;
    /** Cost of one unit. */
    private BigDecimal itemCost;
    /** Extra cost for the whole batch (shipping to you, customs, ...). Optional. */
    private BigDecimal extraCost;
    /** Defaults to the item's currency. */
    private String currencyType;
    /** Defaults to today. Decides FIFO order. */
    private LocalDate purchaseDate;
    private String supplierRef;
    private String notes;
}
