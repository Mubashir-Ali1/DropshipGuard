package org.example.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * MongoDB entity for cached AliExpress product data.
 *
 * Stores a CLEAN, extracted subset of the aliexpress.ds.product.get response —
 * only the fields we actually use — plus cache-management metadata.
 *
 * The `lastFetchedAt` timestamp drives cache freshness: if it's within the
 * TTL window, we serve from Mongo instead of calling AliExpress again.
 */
@Document(collection = "aliexpress_products")
public class AliExpressProduct {

    @Id
    private String id;

    // ── Identity ──
    /** main_product_id from product_id_converter_result. Unique together with {@link #country}. */
    @Field("product_id")
    private String productId;

    /** Ship-to country this reading is for (prices, stock and delivery differ by country). */
    private String country;

    /** Currency AliExpress quoted the prices in (target_currency). Unique together with product id + country. */
    private String currency;

    /** Country-specific product ids, e.g. {US: 3256...}. AliExpress requires the US one for US orders. */
    @Field("sub_product_ids")
    private Map<String, String> subProductIds;

    /** Every id this product is known by (main, sub ids, the id first pasted), so any of them finds it. */
    @Field("id_aliases")
    private List<String> idAliases;

    /** False when AliExpress says the product is offline or not available for dropshipping to {@link #country}. */
    private Boolean available;

    @Field("unavailable_reason")
    private String unavailableReason;

    @Field("first_fetched_at")
    private Instant firstFetchedAt;

    /** US-specific sub product id (from sub_product_id map), if present. */
    @Field("sub_product_id_us")
    private String subProductIdUs;

    // ── Basic info ──
    private String title;

    /** e.g. "onSelling" — used for product-deactivation alerts. */
    @Field("product_status")
    private String productStatus;

    @Field("category_id")
    private Long categoryId;

    @Field("main_image")
    private String mainImage;

    @Field("sales_count")
    private Integer salesCount;

    /** Average buyer rating of the product (0–5); null when AliExpress gives none. */
    @Field("avg_rating")
    private Double avgRating;

    /** Number of buyer reviews. */
    @Field("review_count")
    private Integer reviewCount;

    // ── Supplier / store (for reliability warnings) ──
    private StoreInfo store;

    // ── Logistics ──
    @Field("ship_to_country")
    private String shipToCountry;

    @Field("delivery_time_days")
    private Integer deliveryTimeDays;

    @Field("gross_weight")
    private Double grossWeight;

    // ── SKUs (variants) ──
    private List<Sku> skus;

    // ── Cache management ──
    /** When we last fetched this from AliExpress. Drives cache freshness. */
    @Field("last_fetched_at")
    private Instant lastFetchedAt;

    /** How many times we've refreshed this product. */
    @Field("fetch_count")
    private Integer fetchCount;

    /** Optional convenience flag; freshness is ultimately decided by lastFetchedAt. */
    @Field("is_stale")
    private Boolean isStale;

    // ── Constructors ──
    public AliExpressProduct() {
    }

    // ── Getters & Setters ──
    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getCountry() {
        return country;
    }

    public void setCountry(String country) {
        this.country = country;
    }

    public Map<String, String> getSubProductIds() {
        return subProductIds;
    }

    public void setSubProductIds(Map<String, String> subProductIds) {
        this.subProductIds = subProductIds;
    }

    public List<String> getIdAliases() {
        return idAliases;
    }

    public void setIdAliases(List<String> idAliases) {
        this.idAliases = idAliases;
    }

    public Boolean getAvailable() {
        return available;
    }

    public void setAvailable(Boolean available) {
        this.available = available;
    }

    public String getUnavailableReason() {
        return unavailableReason;
    }

    public void setUnavailableReason(String unavailableReason) {
        this.unavailableReason = unavailableReason;
    }

    public Instant getFirstFetchedAt() {
        return firstFetchedAt;
    }

    public void setFirstFetchedAt(Instant firstFetchedAt) {
        this.firstFetchedAt = firstFetchedAt;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getProductId() {
        return productId;
    }

    public void setProductId(String productId) {
        this.productId = productId;
    }

    public String getSubProductIdUs() {
        return subProductIdUs;
    }

    public void setSubProductIdUs(String subProductIdUs) {
        this.subProductIdUs = subProductIdUs;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getProductStatus() {
        return productStatus;
    }

    public void setProductStatus(String productStatus) {
        this.productStatus = productStatus;
    }

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    public String getMainImage() {
        return mainImage;
    }

    public void setMainImage(String mainImage) {
        this.mainImage = mainImage;
    }

    public Integer getSalesCount() {
        return salesCount;
    }

    public void setSalesCount(Integer salesCount) {
        this.salesCount = salesCount;
    }

    public Double getAvgRating() {
        return avgRating;
    }

    public void setAvgRating(Double avgRating) {
        this.avgRating = avgRating;
    }

    public Integer getReviewCount() {
        return reviewCount;
    }

    public void setReviewCount(Integer reviewCount) {
        this.reviewCount = reviewCount;
    }

    public StoreInfo getStore() {
        return store;
    }

    public void setStore(StoreInfo store) {
        this.store = store;
    }

    public String getShipToCountry() {
        return shipToCountry;
    }

    public void setShipToCountry(String shipToCountry) {
        this.shipToCountry = shipToCountry;
    }

    public Integer getDeliveryTimeDays() {
        return deliveryTimeDays;
    }

    public void setDeliveryTimeDays(Integer deliveryTimeDays) {
        this.deliveryTimeDays = deliveryTimeDays;
    }

    public Double getGrossWeight() {
        return grossWeight;
    }

    public void setGrossWeight(Double grossWeight) {
        this.grossWeight = grossWeight;
    }

    public List<Sku> getSkus() {
        return skus;
    }

    public void setSkus(List<Sku> skus) {
        this.skus = skus;
    }

    public Instant getLastFetchedAt() {
        return lastFetchedAt;
    }

    public void setLastFetchedAt(Instant lastFetchedAt) {
        this.lastFetchedAt = lastFetchedAt;
    }

    public Integer getFetchCount() {
        return fetchCount;
    }

    public void setFetchCount(Integer fetchCount) {
        this.fetchCount = fetchCount;
    }

    public Boolean getIsStale() {
        return isStale;
    }

    public void setIsStale(Boolean isStale) {
        this.isStale = isStale;
    }
}