package org.example.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

/** The last AliExpress price and stock reading of a dropshipping product (one per product). */
@Data
@NoArgsConstructor
@Document(collection = "dropship_readings")
public class DropshipReading {

    @Id
    @JsonIgnore
    private String id;
    @JsonIgnore
    private String clientId;
    private String productId;
    private String country;
    private String title;
    private String currency;
    private Double priceMin;
    private Double priceMax;
    private Integer totalStock;
    private Integer variantCount;
    private Integer inStockVariants;
    private Boolean available;
    private String unavailableReason;
    /** When AliExpress was asked (as AliExpress / the lookup reported it). */
    private String fetchedAt;
    private Boolean stale;
    private List<String> warnings;
    private Instant savedAt;
    private String savedBy;
}
