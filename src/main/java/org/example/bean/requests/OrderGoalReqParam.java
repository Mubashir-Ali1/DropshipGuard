package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** Monthly goal for a client's stock orders. Give a profit target, an orders target, or both. */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class OrderGoalReqParam {
    private BigDecimal monthlyProfitTarget;
    private Integer monthlyOrdersTarget;
}
