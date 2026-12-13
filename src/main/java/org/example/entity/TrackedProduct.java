package org.example.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * An AliExpress product a client watches on the Price tracker. Auto-tracked products are checked every
 * {@link #intervalHours} (at most {@code max-auto-per-client} per client); manual ones only when the user presses
 * "Check now". Each check is kept as a {@link PriceSnapshot}.
 */
@Data
@NoArgsConstructor
@Document(collection = "price_trackers")
public class TrackedProduct {

    public enum Status { PENDING, OK, UNAVAILABLE, ERROR }

    @Id
    private String id;
    private String clientId;
    /** AliExpress main product id (unique per client + country + currency). */
    private String productId;
    /** Every id this product is known by (main, country ids, the one pasted), so duplicates are caught. */
    private List<String> idAliases = new ArrayList<>();
    /** The link the user pasted. */
    private String sourceUrl;
    private String productUrl;
    private String title;
    private String image;
    /** Ship-to country and currency the prices are for (fixed for the tracker's life, so history compares). */
    private String country;
    private String currency;
    /** How often an auto-tracked product is checked (kept for manual ones, used when switched back to auto). */
    private int intervalHours;
    /**
     * true = the scheduler checks it every {@link #intervalHours}; false = manual ("Check now" only).
     * null only on trackers saved before auto/manual existed (set on startup).
     */
    private Boolean autoTrack;
    /** When auto-tracking was last turned on: the earliest ones keep their slot if a limit is ever exceeded. */
    private Instant autoSince;
    /** Old "paused" flag, read once to migrate (paused → manual). */
    @JsonIgnore
    private boolean paused;
    private Status status = Status.PENDING;
    private String lastError;
    private int consecutiveFailures;
    private int checkCount;
    private Instant createdAt;
    private Instant lastCheckedAt;
    private Instant lastSuccessAt;
    /** Next automatic check; null for manual products. */
    private Instant nextCheckAt;
    /** Set while a scheduler run is checking it, so two servers never check the same product at once. */
    @JsonIgnore
    private Instant leaseUntil;

    /** Alert when the lowest price is at or below this. */
    private BigDecimal targetPrice;
    private String note;
    /** Notes from setting it up, e.g. "AliExpress doesn't quote prices in PKR, so they are shown in USD." */
    private List<String> setupNotes = new ArrayList<>();

    private PriceReading latest;
    private PriceChanges latestChanges;
    private BigDecimal firstPrice;
    private BigDecimal lowestPrice;
    private Instant lowestPriceAt;
    private BigDecimal highestPrice;
    private Instant highestPriceAt;
}
