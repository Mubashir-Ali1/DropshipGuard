package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.Date;

/**
 * A one-time "Connect AliExpress" ticket. The admin starts the connection, gets a random state, and AliExpress
 * sends it back to the callback; only a known, unused, unexpired state is accepted. This stops anyone else
 * from pushing their own AliExpress account (or garbage) into the server through the public callback.
 * Expired tickets are deleted automatically by a TTL index on {@link #expiresAt}.
 */
@Data
@NoArgsConstructor
@Document(collection = "aliexpress_oauth_states")
public class OAuthState {
    @Id
    private String id;
    private String state;
    private Date createdAt;
    /** TTL index: MongoDB deletes the ticket after this time. */
    private Date expiresAt;
    private boolean used;
    private Date usedAt;
}
