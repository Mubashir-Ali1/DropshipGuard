package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** An AliExpress product as the app shows it: prices and stock per variant, plus how fresh the reading is. */
@Data
@NoArgsConstructor
public class SupplierProductView {
    private String productId;
    /** The id AliExpress wants for this country (e.g. the US sub id); falls back to the main id. */
    private String countryProductId;
    private String country;
    private String productUrl;
    private String title;
    private String image;
    private String status;
    private boolean available;
    private String unavailableReason;
    private String currency;
    /** Lowest / highest current price across variants (what you pay, sale price included). */
    private BigDecimal priceMin;
    private BigDecimal priceMax;
    /** Lowest / highest list price before any sale. */
    private BigDecimal regularPriceMin;
    private BigDecimal regularPriceMax;
    private int totalStock;
    private int variantCount;
    private int inStockVariants;
    private boolean singleVariant;
    private Integer deliveryDays;
    private String storeName;
    private Double storeRating;
    private Double storeShippingRating;
    private Double storeCommunicationRating;
    private String storeCountry;
    /** Orders AliExpress reports for the product (all time). */
    private Integer salesCount;
    /** Average buyer rating 0–5; null when nobody has rated it. */
    private Double rating;
    private Integer reviewCount;
    private List<Variant> variants = new ArrayList<>();
    private Instant fetchedAt;
    private long ageMinutes;
    /** True when served from the database instead of a fresh AliExpress call. */
    private boolean fromCache;
    /** True when AliExpress couldn't be reached and older data is shown instead. */
    private boolean stale;
    private List<String> warnings = new ArrayList<>();

    @Data
    @NoArgsConstructor
    public static class Variant {
        private String skuId;
        private String name;
        private BigDecimal price;
        private BigDecimal regularPrice;
        private int stock;
        private boolean outOfStock;
        private String image;
    }
}
