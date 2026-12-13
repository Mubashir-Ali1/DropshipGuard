package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What a tracked AliExpress product looked like at one check: price, stock, sales, rating, delivery and store.
 * Kept on the tracker (latest) and in every history snapshot.
 */
@Data
@NoArgsConstructor
public class PriceReading {
    private Instant fetchedAt;
    private boolean available;
    private String unavailableReason;
    private String status;
    private String currency;
    /** Lowest / highest current price across variants (sale price included). */
    private BigDecimal priceMin;
    private BigDecimal priceMax;
    /** List price before the sale. */
    private BigDecimal regularPriceMin;
    private BigDecimal regularPriceMax;
    private int totalStock;
    private int variantCount;
    private int inStockVariants;
    /** All-time orders AliExpress reports. */
    private Integer salesCount;
    private Double rating;
    private Integer reviewCount;
    private Integer deliveryDays;
    private String storeName;
    private Double storeRating;
    private Double storeShippingRating;
    private Double storeCommunicationRating;
    private List<Variant> variants = new ArrayList<>();

    @Data
    @NoArgsConstructor
    public static class Variant {
        private String skuId;
        private String name;
        private BigDecimal price;
        private int stock;
    }
}
