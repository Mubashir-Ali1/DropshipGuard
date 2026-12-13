package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class ProfitFormulaReqParam {
    /** e.g. "salePrice - costOfGoods - ebayFees - shipping". Blank = reset to the default formula. */
    private String formula;
}
