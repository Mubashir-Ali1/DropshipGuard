package org.example.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.time.LocalDateTime;

/**
 * A person who signs in: the owner (creates accounts), a VA, or a member of a VA's team (added by that VA on the
 * My team page). There is no sign-up.
 * Secrets are never sent to the browser.
 */
@Data
@NoArgsConstructor
@Document(collection = "user")
public class Users {
    public static final String ROLE_OWNER = "OWNER";
    public static final String ROLE_VA = "VA";
    public static final String ROLE_MEMBER = "MEMBER";

    @Id
    @Indexed
    private String id;
    private String name;
    private LocalDateTime dateTime;
    private String email;
    /** Legacy plain-text password: hashed into {@link #passwordHash} and removed on startup. Never sent out. */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String password;
    /** PBKDF2 hash ("pbkdf2$iterations$salt$hash"). Never sent out. */
    @JsonIgnore
    private String passwordHash;
    private String role;
    private String contactNumber;
    /** False = switched off by the owner: can't sign in, existing sessions end. Null (older records) = active. */
    private Boolean active;
    /** True after the owner sets or resets the password: the user picks their own at the next sign-in. */
    private Boolean mustChangePassword;
    private Instant lastLoginAt;
    /** Last time they used the app (updated at most every few minutes): "active 5 min ago" on My team. */
    private Instant lastActiveAt;
    private Instant passwordChangedAt;
    private String createdBy;
    /** Team members only: the VA (or owner) whose team they are in. One person works for one VA. */
    private String vaId;
    /** Team members only: what they do, e.g. "Order entry" (shown on the My team page). */
    private String title;
    /** Set when removed from a team: can't sign in, not listed; the record stays so their work keeps a name. */
    private Instant removedAt;
    /** Team members only: their role in the team ({@link TeamRole}), i.e. what they may do and see. */
    private String teamRoleId;
    /** VAs / the owner: when their team got the ready-made roles (once; deleting them doesn't bring them back). */
    private Instant rolesSeededAt;
    /** Team members only: the clients of their VA they work on (ignored when {@link #allClients} is set). */
    private java.util.List<String> clientIds;
    /** Team members only: every client of their VA, also the ones added later. */
    private Boolean allClients;

    /** "Admin" / "owner" (older records) and "OWNER" all mean the owner. */
    public boolean ownerRole() {
        return role != null && (role.equalsIgnoreCase(ROLE_OWNER) || role.equalsIgnoreCase("admin"));
    }

    public boolean memberRole() {
        return ROLE_MEMBER.equalsIgnoreCase(role);
    }

    public boolean removed() {
        return removedAt != null;
    }

    public boolean enabled() {
        return (active == null || active) && removedAt == null;
    }

    public boolean passwordSet() {
        return passwordHash != null && !passwordHash.isBlank();
    }
}
