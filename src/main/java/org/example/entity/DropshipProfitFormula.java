package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * A client's dropshipping profit formula (one per client). No document = the default formula.
 * Kept apart from {@link Client#getProfitFormula()}, which is the free-text formula of stock orders.
 */
@Data
@NoArgsConstructor
@Document(collection = "dropship_profit_formulas")
public class DropshipProfitFormula {

    @Id
    private String id;
    @Indexed(unique = true, name = "dpf_client_unique")
    private String clientId;
    /** Null = default formula (after "Reset to default"). */
    private DropshipProfitRules rules;
    /** The formula before the last change, for "Undo last change". Null = the default. */
    private DropshipProfitRules previous;
    private boolean hasPrevious;
    /** Goes up on every save; a save naming an older revision is refused (changed in another tab or by another VA). */
    private long revision;
    private Instant createdAt;
    private Instant updatedAt;
}
