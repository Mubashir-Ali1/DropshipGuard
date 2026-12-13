package org.example.bean.requests;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Mark a purchase order as arrived. Lines left out are taken as fully received with nothing damaged. */
@Data
@NoArgsConstructor
public class ReceivePurchaseOrderReqParam {
    /** Defaults to today. */
    private LocalDate receivedDate;
    /** Final shipping, if it differs from what was entered on the order. Null keeps it. */
    private BigDecimal shippingCost;
    private List<Line> lines;

    @Data
    @NoArgsConstructor
    public static class Line {
        private String lineId;
        /** Good units that arrived. */
        private Integer qtyReceived;
        /** Damaged but sellable: kept in stock. */
        private Integer qtyDamagedSellable;
        /** Damaged and not sellable: written off. */
        private Integer qtyDamaged;
        private String damageNote;
    }
}
