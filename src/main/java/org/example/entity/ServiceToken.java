package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/**
 * The AliExpress account connected to this SaaS (one per server). All times are UTC.
 *
 * With the AliExpress app set to "Online", the access token lasts ~30 days and is renewed automatically with
 * the refresh token; the refresh token lasts ~60 days and is NOT extended by renewing, so an admin has to
 * reconnect before {@link #refreshExpiresAt}.
 */
@Data
@NoArgsConstructor
@Document(collection = "service_tokens")
public class ServiceToken {
    @Id
    private String id;
    private String accessToken;
    private String refreshToken;
    /** When the access token stops working (UTC). Field name kept for existing data. */
    private LocalDateTime expiresAt;
    /** When the refresh token stops working (UTC); after that a full reconnect is needed. */
    private LocalDateTime refreshExpiresAt;
    /** AliExpress account name / id of the connected account (for the admin status page). */
    private String account;
    private String aeUserId;
    private LocalDateTime connectedAt;
    private LocalDateTime lastRefreshAt;
    private String lastRefreshError;
    private LocalDateTime lastRefreshErrorAt;
    private int refreshFailures;
}
