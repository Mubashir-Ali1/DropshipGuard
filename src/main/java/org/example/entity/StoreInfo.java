package org.example.entity;


import org.springframework.data.mongodb.core.mapping.Field;

/**
 * Supplier / store information, embedded inside AliExpressProduct.
 *
 * The ratings here power "risky supplier" warnings — especially
 * itemAsDescribedRating, which correlates with return/complaint risk.
 */
public class StoreInfo {

    @Field("store_id")
    private Long storeId;

    @Field("store_name")
    private String storeName;

    @Field("store_country_code")
    private String storeCountryCode;

    @Field("shipping_speed_rating")
    private Double shippingSpeedRating;

    @Field("communication_rating")
    private Double communicationRating;

    /** Below ~4.0 is a useful threshold for flagging risky suppliers. */
    @Field("item_as_described_rating")
    private Double itemAsDescribedRating;

    public StoreInfo() {
    }

    public Long getStoreId() {
        return storeId;
    }

    public void setStoreId(Long storeId) {
        this.storeId = storeId;
    }

    public String getStoreName() {
        return storeName;
    }

    public void setStoreName(String storeName) {
        this.storeName = storeName;
    }

    public String getStoreCountryCode() {
        return storeCountryCode;
    }

    public void setStoreCountryCode(String storeCountryCode) {
        this.storeCountryCode = storeCountryCode;
    }

    public Double getShippingSpeedRating() {
        return shippingSpeedRating;
    }

    public void setShippingSpeedRating(Double shippingSpeedRating) {
        this.shippingSpeedRating = shippingSpeedRating;
    }

    public Double getCommunicationRating() {
        return communicationRating;
    }

    public void setCommunicationRating(Double communicationRating) {
        this.communicationRating = communicationRating;
    }

    public Double getItemAsDescribedRating() {
        return itemAsDescribedRating;
    }

    public void setItemAsDescribedRating(Double itemAsDescribedRating) {
        this.itemAsDescribedRating = itemAsDescribedRating;
    }
}
