package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** One check of a tracked product (history row). */
@Data
@NoArgsConstructor
@Document(collection = "price_snapshots")
public class PriceSnapshot {

    public enum Source { INITIAL, SCHEDULED, MANUAL }

    @Id
    private String id;
    private String trackerId;
    private String clientId;
    private Instant fetchedAt;
    private Source source;
    private PriceReading reading;
    private PriceChanges changes;
}
