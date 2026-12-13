package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Date;

/**
 * What a user had typed in the Add order window for one client but not saved yet. Kept for a day (a TTL index removes
 * it after {@code expiresAt}), so it's there on any computer the user opens the window on.
 */
@Data
@NoArgsConstructor
@Document(collection = "add_order_drafts")
public class AddOrderDraft {

    @Id
    private String id;
    private String userId;
    private String clientId;
    /** The form as the page saved it (JSON text; the server only stores it). */
    private String draft;
    private Instant savedAt;
    /** Mongo removes the draft after this time (TTL index). */
    private Date expiresAt;
}
