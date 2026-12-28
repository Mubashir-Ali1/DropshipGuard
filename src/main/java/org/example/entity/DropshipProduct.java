package org.example.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** A product a client sells by dropshipping: saved once, reused for every order of it (DropProduct on the pages). */
@Data
@NoArgsConstructor
@Document(collection = "dropship_products")
public class DropshipProduct {

    @Id
    private String id;
    private String clientId;
    private String title;
    /** The title as a slug ("BAMBOO-CUTTING-BOARD"): one product per name per client. */
    @JsonIgnore
    private String titleKey;
    /** eBay item number (optional). */
    private String itemNumber;
    private String aliexpressUrl;
    /** The AliExpress product number taken from the link. */
    private String aliProductId;
    /** dropship, or stock for products recorded here before stock moved to the Stock orders page. */
    private String sourcingType;
    /** Cost per unit of the last order, prefilled on the next one. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.DROP_COSTS)
    private BigDecimal lastUnitCost;
    /** Postage the seller pays per order when it isn't bought on the marketplace (used when the page shows no label). */
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal defaultPostage;
    private Instant createdAt;
    private String createdBy;
    private Instant updatedAt;
    private String updatedBy;
    @Version
    private Long revision;
}
