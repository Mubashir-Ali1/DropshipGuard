package org.example.Service.profit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;

/** Values available to a profit formula. Every value is passed as BigDecimal so the math stays exact. */
public record ProfitInputs(BigDecimal salePrice,
                           int quantity,
                           BigDecimal unitCost,
                           BigDecimal costOfGoods,
                           BigDecimal ebayFees,
                           BigDecimal shipping,
                           BigDecimal clientProfitShare) {

    Map<String, Object> asMap() {
        Map<String, Object> map = new HashMap<>();
        map.put("salePrice", scaled(salePrice));
        map.put("quantity", BigDecimal.valueOf(quantity).setScale(4));
        map.put("unitCost", scaled(unitCost));
        map.put("costOfGoods", scaled(costOfGoods));
        map.put("ebayFees", scaled(ebayFees));
        map.put("shipping", scaled(shipping));
        map.put("clientProfitShare", scaled(clientProfitShare));
        return map;
    }

    /** Scale 4 keeps divisions precise (SpEL divides using the operands' scale). */
    private static BigDecimal scaled(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(4, RoundingMode.HALF_UP);
    }
}
