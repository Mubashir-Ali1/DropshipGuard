package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * A saved Client Excel Sheet layout. Two kinds, told apart by {@link #ownerKey}:
 * "client:&lt;clientId&gt;" (one client's own layout) and "user:&lt;userId&gt;" (the user's default, used by clients
 * without their own layout, including clients added later).
 */
@Data
@NoArgsConstructor
@Document(collection = "client_sheet_layouts")
public class ClientSheetSettings {

    @Id
    private String id;
    /** Unique: "client:&lt;clientId&gt;" or "user:&lt;userId&gt;". */
    private String ownerKey;
    private String userId;
    /** Null for the user's default. */
    private String clientId;
    private ClientSheetLayout layout;
    /** Goes up on every save; a save naming an older revision is refused (changed in another tab or by another VA). */
    private long revision;
    /** Set when the layout came from "use for all clients" on another client. */
    private String copiedFromClientId;
    private Instant createdAt;
    private Instant updatedAt;
}
