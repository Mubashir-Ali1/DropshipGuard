package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** What changed since the previous check. Null fields = no previous value to compare with. */
@Data
@NoArgsConstructor
public class PriceChanges {
    /** True for the very first reading of a tracker. */
    private boolean first;
    /** Change of the lowest price (current − previous). */
    private BigDecimal priceDelta;
    /** Same, in percent of the previous price. */
    private Double pricePct;
    private Integer salesDelta;
    private Integer stockDelta;
    private Double ratingDelta;
    private Integer reviewDelta;
    private Integer deliveryDelta;
    /** Variants whose price changed. */
    private int variantsRepriced;
    /** "WENT_UNAVAILABLE", "BACK_AVAILABLE", "WENT_OUT_OF_STOCK", "BACK_IN_STOCK" or null. */
    private String availability;
}
