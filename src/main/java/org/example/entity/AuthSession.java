package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * One signed-in browser. Only the SHA-256 of the token is stored, so a database leak doesn't hand out sessions.
 * Mongo removes expired sessions by itself (TTL index on expiresAt).
 */
@Data
@NoArgsConstructor
@Document(collection = "auth_sessions")
public class AuthSession {
    @Id
    private String id;
    private String tokenHash;
    private String userId;
    /** "Keep me signed in": a long idle window instead of a short one. */
    private boolean remember;
    private Instant createdAt;
    private Instant lastSeenAt;
    private Instant expiresAt;
    private String ip;
    private String userAgent;
    /** null = a browser that signed in; {@link #EXTENSION} = a token made by "Connect extension" (can only save orders). */
    private String kind;
    /** The name the user gave the extension's token ("Work laptop"), so they can tell their tokens apart. */
    private String label;

    public static final String EXTENSION = "EXTENSION";

    public boolean extension() {
        return EXTENSION.equals(kind);
    }
}
