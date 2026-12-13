package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.RefundType;
import org.example.enums.ReturnReason;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Record (or correct) a refund on an order. */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class RefundOrderReqParam {
    private RefundType type;
    /** Required for PARTIAL. FULL always refunds the whole sale price. */
    private BigDecimal amount;
    /** Did the buyer send the item back? */
    private Boolean itemReturned;
    /** Units that came back. Defaults to the whole order when the item was returned. */
    private Integer qtyReturned;
    /** Returned units that can be sold again. Defaults to all returned units. */
    private Integer qtyRestocked;
    private BigDecimal returnShippingCost;
    private BigDecimal ebayFeeCredit;
    private ReturnReason reason;
    private String returnTrackingNumber;
    /** Defaults to today. */
    private LocalDate refundDate;
    private String note;
}
