package org.example.Service.auth;

import org.bson.Document;
import org.example.common.AuthException;
import org.example.common.BusinessException;
import org.example.common.SlidingWindowLimiter;
import org.example.entity.AuthSession;
import org.example.entity.Users;
import org.example.repository.ClientRepository;
import org.example.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Sign-in for the owner and VAs (no sign-up: the owner creates accounts).
 *
 * <ul>
 *   <li>Passwords: PBKDF2 hashes; older plain-text passwords are hashed once on startup.</li>
 *   <li>Sessions: a random token for the browser, only its SHA-256 in the database; idle timeout 12 hours
 *       ("keep me signed in": 30 days), never longer than 7 / 90 days in total.</li>
 *   <li>Brute force: 5 wrong passwords per email or 20 per address within 15 minutes lock sign-in for a while.</li>
 *   <li>Errors don't tell whether an email has an account.</li>
 * </ul>
 */
@Service
public class AuthService {

    private static final Logger LOG = LoggerFactory.getLogger(AuthService.class);
    static final String SESSIONS = "auth_sessions";
    static final String USERS = "user";
    static final Duration IDLE_SHORT = Duration.ofHours(12);
    static final Duration IDLE_LONG = Duration.ofDays(30);
    static final Duration MAX_SHORT = Duration.ofDays(7);
    static final Duration MAX_LONG = Duration.ofDays(90);
    private static final Duration TOUCH_EVERY = Duration.ofMinutes(5);
    private static final long LOCK_WINDOW_MS = 15 * 60_000L;
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String WRONG = "That email and password don't match. Check them and try again.";

    private final MongoTemplate mongo;
    private final UserRepository users;
    private final ClientRepository clients;
    private final String ownerEmail;
    private final String ownerPassword;
    private final String ownerName;
    private final SlidingWindowLimiter failsPerEmail = new SlidingWindowLimiter(5, LOCK_WINDOW_MS);
    private final SlidingWindowLimiter failsPerIp = new SlidingWindowLimiter(20, LOCK_WINDOW_MS);

    public AuthService(MongoTemplate mongo, UserRepository users, ClientRepository clients,
                       @Value("${app.auth.owner-email:}") String ownerEmail,
                       @Value("${app.auth.owner-password:}") String ownerPassword,
                       @Value("${app.auth.owner-name:Owner}") String ownerName) {
        this.mongo = mongo;
        this.users = users;
        this.clients = clients;
        this.ownerEmail = ownerEmail == null ? "" : ownerEmail.trim().toLowerCase(Locale.ROOT);
        this.ownerPassword = ownerPassword == null ? "" : ownerPassword;
        this.ownerName = ownerName == null || ownerName.isBlank() ? "Owner" : ownerName.trim();
    }

    /** Who is calling: put on the request by the auth interceptor. */
    public record AuthUser(String id, String name, String email, String role, boolean owner, boolean mustChangePassword) {
    }

    /** A user as the browser sees it (no secrets). */
    public record UserView(String id, String name, String email, String role, boolean owner, boolean active,
                           boolean mustChangePassword, Instant lastLoginAt, LocalDateTime createdAt, String contactNumber,
                           int clientCount) {
    }

    public record LoginResult(String token, Instant expiresAt, boolean remember, UserView user) {
    }

    /** A new or reset account: the temporary password is shown to the owner once. */
    public record CredentialResult(UserView user, String temporaryPassword) {
    }

    // ================================================================ startup

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        try {
            mongo.indexOps(SESSIONS).ensureIndex(new Index().on("tokenHash", Sort.Direction.ASC).unique().named("tokenHash_unique"));
            mongo.indexOps(SESSIONS).ensureIndex(new Index().on("userId", Sort.Direction.ASC).named("userId"));
            mongo.indexOps(SESSIONS).ensureIndex(new Index().on("expiresAt", Sort.Direction.ASC).expire(0, TimeUnit.SECONDS).named("expiresAt_ttl"));
        } catch (Exception e) {
            LOG.warn("Session indexes couldn't be created", e);
        }
        try {
            hashLegacyPasswords();
        } catch (Exception e) {
            LOG.error("Hashing old plain-text passwords failed", e);
        }
        try {
            bootstrapOwner();
        } catch (Exception e) {
            LOG.error("Owner account setup failed", e);
        }
    }

    /** Older records kept the password in plain text: hash it and remove the plain copy. */
    void hashLegacyPasswords() {
        // Raw documents: one old record with an odd field can't stop the others from being converted.
        List<Document> legacy = mongo.find(new Query(Criteria.where("password").exists(true).nin(null, "")), Document.class, USERS);
        int done = 0;
        for (Document d : legacy) {
            try {
                Update up = new Update().unset("password");
                Object hash = d.get("passwordHash");
                if (!(hash instanceof String h && !h.isBlank()) && d.get("password") instanceof String plain) {
                    up.set("passwordHash", PasswordHasher.hash(plain)).set("passwordChangedAt", Instant.now());
                }
                mongo.updateFirst(new Query(Criteria.where("_id").is(d.get("_id"))), up, USERS);
                done++;
            } catch (Exception e) {
                LOG.warn("Couldn't hash the plain-text password of user {}", d.get("_id"), e);
            }
        }
        if (done > 0) {
            LOG.info("Hashed {} plain-text password(s)", done);
        }
    }

    /**
     * OWNER_EMAIL + OWNER_PASSWORD: makes sure that account exists and can sign in as owner. An existing account
     * with that email becomes the owner (its clients stay); the password is only set when it has none yet,
     * so changing it in the app isn't undone by a restart.
     */
    void bootstrapOwner() {
        if (ownerEmail.isEmpty() && ownerPassword.isEmpty()) {
            if (mongo.count(new Query(Criteria.where("passwordHash").exists(true)), USERS) == 0) {
                LOG.warn("No account can sign in yet. Set OWNER_EMAIL and OWNER_PASSWORD and restart to create the owner account.");
            }
            return;
        }
        if (!EMAIL.matcher(ownerEmail).matches() || PasswordHasher.weakness(ownerPassword, null, null) != null) {
            LOG.warn("OWNER_EMAIL / OWNER_PASSWORD ignored: need a valid email and a password of 8+ characters mixing letters and numbers");
            return;
        }
        Users u = findByEmail(ownerEmail);
        if (u == null) {
            u = new Users();
            u.setName(ownerName);
            u.setEmail(ownerEmail);
            u.setDateTime(LocalDateTime.now());
            u.setRole(Users.ROLE_OWNER);
            u.setActive(true);
            u.setPasswordHash(PasswordHasher.hash(ownerPassword));
            u.setPasswordChangedAt(Instant.now());
            u.setMustChangePassword(false);
            users.save(u);
            LOG.info("Owner account created for {}", ownerEmail);
            return;
        }
        Update up = new Update().set("role", Users.ROLE_OWNER).set("active", true);
        if (!u.passwordSet()) {
            up.set("passwordHash", PasswordHasher.hash(ownerPassword)).set("passwordChangedAt", Instant.now()).set("mustChangePassword", false);
        }
        mongo.updateFirst(new Query(Criteria.where("_id").is(u.getId())), up, Users.class, USERS);
    }

    // ================================================================ sign in / out

    public LoginResult login(String emailIn, String password, boolean remember, String ip, String userAgent) {
        String email = emailIn == null ? "" : emailIn.trim().toLowerCase(Locale.ROOT);
        if (email.isEmpty() || password == null || password.isEmpty()) {
            throw BusinessException.badRequest("Enter your email and password.");
        }
        if (email.length() > 160 || password.length() > 256) {
            throw new BusinessException(401, WRONG);
        }
        String ipKey = ip == null ? "?" : ip;
        if (failsPerEmail.isBlocked(email) || failsPerIp.isBlocked(ipKey)) {
            throw new BusinessException(429, "Too many wrong attempts. For your safety, sign-in is paused for up to 15 minutes. "
                    + "Try again later or ask your admin to reset your password.");
        }
        Users u = findByEmail(email);
        boolean ok;
        if (u == null || !u.passwordSet()) {
            PasswordHasher.dummyCheck(password);
            ok = false;
        } else {
            ok = PasswordHasher.matches(password, u.getPasswordHash());
        }
        if (!ok) {
            failsPerEmail.record(email);
            failsPerIp.record(ipKey);
            int left = remainingTries(email);
            throw new BusinessException(401, left > 0 && left <= 2
                    ? WRONG + " " + left + " more wrong " + (left == 1 ? "try" : "tries") + " and sign-in pauses for 15 minutes."
                    : WRONG);
        }
        if (!u.enabled()) {
            throw new BusinessException(403, "Your account is switched off. Ask your admin to switch it back on.");
        }
        failsPerEmail.reset(email);

        Instant now = Instant.now();
        String token = newToken();
        AuthSession s = new AuthSession();
        s.setTokenHash(sha256(token));
        s.setUserId(u.getId());
        s.setRemember(remember);
        s.setCreatedAt(now);
        s.setLastSeenAt(now);
        s.setExpiresAt(now.plus(remember ? IDLE_LONG : IDLE_SHORT));
        s.setIp(ip);
        s.setUserAgent(userAgent == null ? null : userAgent.substring(0, Math.min(250, userAgent.length())));
        mongo.insert(s, SESSIONS);
        mongo.updateFirst(new Query(Criteria.where("_id").is(u.getId())), new Update().set("lastLoginAt", now), Users.class, USERS);
        u.setLastLoginAt(now);
        LOG.info("Signed in: {} ({})", u.getEmail(), ip);
        return new LoginResult(token, s.getExpiresAt(), remember, view(u));
    }

    /** Wrong passwords this email may still try before sign-in pauses. */
    private int remainingTries(String email) {
        return Math.max(0, 5 - failsPerEmail.count(email));
    }

    /** The session behind a token, refreshed (sliding idle timeout). 401 when missing, expired or revoked. */
    public AuthUser authenticate(String token) {
        if (token == null || token.isBlank() || token.length() > 200) {
            throw AuthException.unauthorized("Please sign in.");
        }
        AuthSession s = mongo.findOne(new Query(Criteria.where("tokenHash").is(sha256(token.trim()))), AuthSession.class, SESSIONS);
        Instant now = Instant.now();
        if (s == null || s.getExpiresAt() == null || !s.getExpiresAt().isAfter(now)) {
            throw AuthException.unauthorized("Your session has ended. Please sign in again.");
        }
        Users u = s.getUserId() == null ? null : users.findById(s.getUserId()).orElse(null);
        if (u == null || !u.enabled()) {
            mongo.remove(new Query(Criteria.where("_id").is(s.getId())), SESSIONS);
            throw AuthException.unauthorized(u == null ? "Your account no longer exists. Ask your admin."
                    : "Your account is switched off. Ask your admin to switch it back on.");
        }
        if (s.getLastSeenAt() == null || Duration.between(s.getLastSeenAt(), now).compareTo(TOUCH_EVERY) > 0) {
            Instant cap = s.getCreatedAt() == null ? now : s.getCreatedAt().plus(s.isRemember() ? MAX_LONG : MAX_SHORT);
            Instant next = now.plus(s.isRemember() ? IDLE_LONG : IDLE_SHORT);
            if (next.isAfter(cap)) {
                next = cap;
            }
            mongo.updateFirst(new Query(Criteria.where("_id").is(s.getId())), new Update().set("lastSeenAt", now).set("expiresAt", next), SESSIONS);
        }
        return new AuthUser(u.getId(), u.getName(), u.getEmail(), u.ownerRole() ? Users.ROLE_OWNER : Users.ROLE_VA, u.ownerRole(),
                Boolean.TRUE.equals(u.getMustChangePassword()));
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            mongo.remove(new Query(Criteria.where("tokenHash").is(sha256(token.trim()))), SESSIONS);
        }
    }

    public UserView me(AuthUser who) {
        return view(requireUser(who.id()));
    }

    public Instant sessionExpiry(String token) {
        AuthSession s = mongo.findOne(new Query(Criteria.where("tokenHash").is(sha256(token.trim()))), AuthSession.class, SESSIONS);
        return s == null ? null : s.getExpiresAt();
    }

    /** The user picks a new password; other browsers are signed out, this one stays. */
    public UserView changePassword(AuthUser who, String current, String next, String currentToken) {
        Users u = requireUser(who.id());
        if (current == null || !PasswordHasher.matches(current, u.getPasswordHash())) {
            throw BusinessException.badRequest("Your current password isn't right.");
        }
        String weak = PasswordHasher.weakness(next, u.getEmail(), u.getName());
        if (weak != null) {
            throw BusinessException.badRequest(weak);
        }
        if (PasswordHasher.matches(next, u.getPasswordHash())) {
            throw BusinessException.badRequest("Pick a password that is different from the current one.");
        }
        Instant now = Instant.now();
        mongo.updateFirst(new Query(Criteria.where("_id").is(u.getId())),
                new Update().set("passwordHash", PasswordHasher.hash(next)).set("passwordChangedAt", now).set("mustChangePassword", false),
                Users.class, USERS);
        Criteria others = Criteria.where("userId").is(u.getId());
        if (currentToken != null) {
            others = others.and("tokenHash").ne(sha256(currentToken.trim()));
        }
        mongo.remove(new Query(others), SESSIONS);
        return view(requireUser(u.getId()));
    }

    // ================================================================ owner: accounts

    public List<UserView> listUsers() {
        return users.findAll(Sort.by(Sort.Direction.ASC, "dateTime")).stream().map(this::view).toList();
    }

    /** A new account. Blank password = a temporary one is made; the user picks their own at first sign-in. */
    public CredentialResult createUser(AuthUser owner, String name, String emailIn, String role, String password, String phone) {
        String email = cleanEmail(emailIn);
        String cleanName = cleanName(name);
        if (findByEmail(email) != null) {
            throw BusinessException.conflict("An account with " + email + " already exists.");
        }
        boolean generated = password == null || password.isBlank();
        String pwd = generated ? PasswordHasher.temporaryPassword() : password;
        if (!generated) {
            String weak = PasswordHasher.weakness(pwd, email, cleanName);
            if (weak != null) {
                throw BusinessException.badRequest(weak);
            }
        }
        Users u = new Users();
        u.setName(cleanName);
        u.setEmail(email);
        u.setRole(normalizeRole(role));
        u.setContactNumber(phone == null ? null : phone.trim());
        u.setDateTime(LocalDateTime.now());
        u.setActive(true);
        u.setMustChangePassword(true);
        u.setPasswordHash(PasswordHasher.hash(pwd));
        u.setPasswordChangedAt(Instant.now());
        u.setCreatedBy(owner.id());
        Users saved = users.save(u);
        LOG.info("{} created account {} ({})", owner.email(), email, saved.getRole());
        return new CredentialResult(view(saved), pwd);
    }

    public UserView updateUser(AuthUser owner, String id, String name, String emailIn, String role, Boolean active, String phone) {
        Users u = requireUser(id);
        boolean self = u.getId().equals(owner.id());
        String email = cleanEmail(emailIn);
        Users clash = findByEmail(email);
        if (clash != null && !clash.getId().equals(u.getId())) {
            throw BusinessException.conflict("An account with " + email + " already exists.");
        }
        String newRole = normalizeRole(role);
        boolean turnOff = Boolean.FALSE.equals(active);
        if (self && turnOff) {
            throw BusinessException.badRequest("You can't switch off your own account.");
        }
        if (u.ownerRole() && (!Users.ROLE_OWNER.equals(newRole) || turnOff) && activeOwners() <= 1) {
            throw BusinessException.badRequest("This is the only owner. Make someone else an owner first.");
        }
        Update up = new Update().set("name", cleanName(name)).set("email", email).set("role", newRole)
                .set("contactNumber", phone == null ? null : phone.trim());
        if (active != null) {
            up.set("active", active);
        }
        mongo.updateFirst(new Query(Criteria.where("_id").is(u.getId())), up, Users.class, USERS);
        // Switching off needs no session clean-up here: authenticate() checks "active" on every request, so the
        // very next call is refused, and that answer says "switched off" (not a vague "session ended").
        // The sessions are removed at that point, or by the TTL index.
        return view(requireUser(u.getId()));
    }

    /** New temporary password; the user is signed out everywhere and picks their own at the next sign-in. */
    public CredentialResult resetPassword(AuthUser owner, String id) {
        Users u = requireUser(id);
        String pwd = PasswordHasher.temporaryPassword();
        boolean self = u.getId().equals(owner.id());
        mongo.updateFirst(new Query(Criteria.where("_id").is(u.getId())),
                new Update().set("passwordHash", PasswordHasher.hash(pwd)).set("passwordChangedAt", Instant.now())
                        .set("mustChangePassword", !self), Users.class, USERS);
        mongo.remove(new Query(Criteria.where("userId").is(u.getId())), SESSIONS);
        LOG.info("{} reset the password of {}", owner.email(), u.getEmail());
        return new CredentialResult(view(requireUser(u.getId())), pwd);
    }

    /** Signs a user out on every browser. */
    public void signOutEverywhere(String userId) {
        mongo.remove(new Query(Criteria.where("userId").is(userId)), SESSIONS);
    }

    // ================================================================ helpers

    private long activeOwners() {
        return users.findAll().stream().filter(x -> x.ownerRole() && x.enabled()).count();
    }

    private Users requireUser(String id) {
        if (id == null || id.isBlank()) {
            throw BusinessException.notFound("This account no longer exists.");
        }
        return users.findById(id.trim()).orElseThrow(() -> BusinessException.notFound("This account no longer exists."));
    }

    Users findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        Query q = new Query(Criteria.where("email").regex("^" + Pattern.quote(email.trim()) + "$", "i"));
        return mongo.findOne(q, Users.class, USERS);
    }

    private static String cleanEmail(String email) {
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty() || e.length() > 160 || !EMAIL.matcher(e).matches()) {
            throw BusinessException.badRequest("Enter a valid email address.");
        }
        return e;
    }

    private static String cleanName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) {
            throw BusinessException.badRequest("Enter the person's name.");
        }
        if (n.length() > 80) {
            throw BusinessException.badRequest("Use at most 80 characters for the name.");
        }
        return n;
    }

    static String normalizeRole(String role) {
        return role != null && (role.equalsIgnoreCase(Users.ROLE_OWNER) || role.equalsIgnoreCase("admin")) ? Users.ROLE_OWNER : Users.ROLE_VA;
    }

    UserView view(Users u) {
        int count = u.getId() == null ? 0 : clients.findByUserId(u.getId()).size();
        return new UserView(u.getId(), u.getName(), u.getEmail(), u.ownerRole() ? Users.ROLE_OWNER : Users.ROLE_VA, u.ownerRole(),
                u.enabled(), Boolean.TRUE.equals(u.getMustChangePassword()), u.getLastLoginAt(), u.getDateTime(), u.getContactNumber(), count);
    }

    private static String newToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
