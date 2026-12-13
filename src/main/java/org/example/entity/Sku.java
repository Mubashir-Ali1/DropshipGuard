package org.example.entity;
import org.springframework.data.mongodb.core.mapping.Field;

import java.math.BigDecimal;
import java.util.List;

/**
 * A single SKU (variant) of an AliExpress product, embedded inside AliExpressProduct.
 *
 * This is the important part for a dropshipping tool: each variant has its own
 * price, stock, and currency. NEVER assume one price per product — track per SKU.
 *
 * Note on prices: stored as BigDecimal to avoid floating-point rounding errors
 * in money math (never use double for currency).
 */
public class Sku {

    @Field("sku_id")
    private String skuId;

    /** Raw attribute string, e.g. "14:100013777#12pcs". Kept for exact matching. */
    @Field("sku_attr")
    private String skuAttr;

    /** Human-readable variant name, e.g. "12pcs". */
    @Field("variant_name")
    private String variantName;

    /** Decoded properties (Color, Size, Ships From, etc.). */
    private List<SkuProperty> properties;

    /** Primary cost field for profit calc (the discounted/promo price). */
    @Field("offer_sale_price")
    private BigDecimal offerSalePrice;

    /** The "was"/base price, for reference and change detection. */
    @Field("sku_price")
    private BigDecimal skuPrice;

    /** IMPORTANT: read from the SKU-level currency_code, NOT the base-info one. */
    private String currency;

    /** Exact stock count. 0 = out of stock (drives out-of-stock alerts). */
    @Field("available_stock")
    private Integer availableStock;

    @Field("price_include_tax")
    private Boolean priceIncludeTax;

    @Field("sku_image")
    private String skuImage;

    public Sku() {
    }

    public String getSkuId() {
        return skuId;
    }

    public void setSkuId(String skuId) {
        this.skuId = skuId;
    }

    public String getSkuAttr() {
        return skuAttr;
    }

    public void setSkuAttr(String skuAttr) {
        this.skuAttr = skuAttr;
    }

    public String getVariantName() {
        return variantName;
    }

    public void setVariantName(String variantName) {
        this.variantName = variantName;
    }

    public List<SkuProperty> getProperties() {
        return properties;
    }

    public void setProperties(List<SkuProperty> properties) {
        this.properties = properties;
    }

    public BigDecimal getOfferSalePrice() {
        return offerSalePrice;
    }

    public void setOfferSalePrice(BigDecimal offerSalePrice) {
        this.offerSalePrice = offerSalePrice;
    }

    public BigDecimal getSkuPrice() {
        return skuPrice;
    }

    public void setSkuPrice(BigDecimal skuPrice) {
        this.skuPrice = skuPrice;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public Integer getAvailableStock() {
        return availableStock;
    }

    public void setAvailableStock(Integer availableStock) {
        this.availableStock = availableStock;
    }

    /** Convenience helper for out-of-stock checks. */
    public boolean isOutOfStock() {
        return availableStock == null || availableStock <= 0;
    }

    public Boolean getPriceIncludeTax() {
        return priceIncludeTax;
    }

    public void setPriceIncludeTax(Boolean priceIncludeTax) {
        this.priceIncludeTax = priceIncludeTax;
    }

    public String getSkuImage() {
        return skuImage;
    }

    public void setSkuImage(String skuImage) {
        this.skuImage = skuImage;
    }
}