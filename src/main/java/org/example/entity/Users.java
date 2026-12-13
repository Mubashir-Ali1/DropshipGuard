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
 * A person who signs in: the owner (creates accounts) or a VA. There is no sign-up; the owner creates accounts.
 * Secrets are never sent to the browser.
 */
@Data
@NoArgsConstructor
@Document(collection = "user")
public class Users {
    public static final String ROLE_OWNER = "OWNER";
    public static final String ROLE_VA = "VA";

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
    private Instant passwordChangedAt;
    private String createdBy;

    /** "Admin" / "owner" (older records) and "OWNER" all mean the owner. */
    public boolean ownerRole() {
        return role != null && (role.equalsIgnoreCase(ROLE_OWNER) || role.equalsIgnoreCase("admin"));
    }

    public boolean enabled() {
        return active == null || active;
    }

    public boolean passwordSet() {
        return passwordHash != null && !passwordHash.isBlank();
    }
}
