package org.example.entity;


import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import org.example.enums.ClientSchedulerEmailTime;

import java.time.LocalDateTime;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;


@Data
@NoArgsConstructor
@Document(collection = "client")
public class Client {
    @Id
    @Indexed
    private String id;
    private String clientName;
    @Indexed
    private LocalDateTime createdDate;
    @Indexed
    @OnlyWith(Perm.CLIENT_CONTACT)
    private String clientEmail;
    @OnlyWith(Perm.CLIENT_CONTACT)
    private String clientPhone;
    private String clientCountry;
    private String clientState;
    private String clientCity;
    private String userId;
    private String clientCurrency;
    /** The client's (eBay account owner's) share of the profit, percent. The VA keeps the rest (100 - this). */
    @OnlyWith(Perm.SEE_AGREEMENT)
    private int clientProfitShare;
    private ClientSchedulerEmailTime scheduleEmailTime;
    /** Custom profit formula for this client's orders. Null = the default formula. */
    @OnlyWith(Perm.PROFIT_FORMULA)
    private String profitFormula;
    /**
     * Return on investment this client aims for, percent (ROI = profit ÷ all costs, eBay fees included). Colours ROI
     * green at or above it, amber between 0 and it, red below 0. Null = {@link #DEFAULT_ROI_TARGET}.
     */
    private Integer roiTarget;
    /**
     * The client's seller accounts (username + site). Optional: the order capture extension recognises the client by
     * these. A username belongs to one client of the VA only. Null/empty = none linked yet.
     */
    private java.util.List<ClientStore> stores;
    /** Private or business seller (null = not set yet). */
    private org.example.enums.SellerType sellerType;
    /** VAT on sales (null = NONE). */
    private org.example.enums.VatMode vatMode;
    /** Flat rate percent, for {@link org.example.enums.VatMode#FLAT_RATE} only. */
    @org.springframework.data.mongodb.core.mapping.Field(targetType = org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128)
    private java.math.BigDecimal vatRate;
    /** VAT counts on orders from this day on (avoids counting it twice on older orders that have it in "Other charges"). */
    private java.time.LocalDate vatFrom;
    /** Per-click ads (not tied to one order) per month, counted in the client's profit and ROI. Null = 0. */
    @org.springframework.data.mongodb.core.mapping.Field(targetType = org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128)
    @OnlyWith(Perm.SEE_COSTS)
    private java.math.BigDecimal monthlyAdsCost;

    public static final int DEFAULT_ROI_TARGET = 25;
    public static final int MAX_ROI_TARGET = 1000;
}
