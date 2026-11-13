package app.carenet.auth;

import app.carenet.auth.AuthDtos.*;
import app.carenet.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class Accounts {
    /** A real hash of a random password: unknown emails take as long to check as known ones. */
    private final String dummyHash;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final LoginLimiter limiter;
    private final Clock clock;

    public Accounts(UserRepository users, PasswordEncoder encoder, TokenService tokens, LoginLimiter limiter, Clock clock) {
        this.users = users;
        this.encoder = encoder;
        this.tokens = tokens;
        this.limiter = limiter;
        this.clock = clock;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    static String normalise(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /** 8+ characters, at most 72 bytes (bcrypt ignores the rest), and not the email itself. */
    static void checkPassword(String field, String password, String email) {
        if (password == null || password.length() < 8) throw ApiException.invalid(field, "Password must be at least 8 characters");
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw ApiException.invalid(field, "Password can be at most 72 bytes");
        if (password.isBlank()) throw ApiException.invalid(field, "Password can't be only spaces");
        if (password.trim().equalsIgnoreCase(email)) throw ApiException.invalid(field, "Password can't be your email address");
    }

    private OffsetDateTime now() { return OffsetDateTime.now(clock); }

    private TokenResponse tokenFor(User u) {
        var t = tokens.issue(u);
        return new TokenResponse(t.token(), "Bearer", t.expiresAt(), UserView.of(u));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenResponse login(LoginRequest req, String client) {
        String email = normalise(req.email());
        long wait = limiter.blockedFor(client, email);
        if (wait > 0)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts", "Too many failed attempts. Try again in " + wait + " seconds.", null, wait);
        User u = users.findByEmail(email).orElse(null);
        boolean ok = encoder.matches(req.password(), u == null ? dummyHash : u.getPasswordHash());
        if (u == null || !ok) {
            limiter.failed(client, email);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Email or password is incorrect", null);
        }
        if (!u.isActive()) throw new ApiException(HttpStatus.FORBIDDEN, "account_disabled", "This account has been disabled. Ask an administrator.", null);
        limiter.succeeded(client, email);
        u.loggedIn(now());
        return tokenFor(u);
    }

    @Transactional
    public User create(String name, String rawEmail, String password, String role) {
        String email = normalise(rawEmail);
        checkPassword("password", password, email);
        if (users.existsByEmail(email)) throw ApiException.conflict("email_taken", "An account with this email already exists", "email");
        return users.save(new User(email, name.trim(), encoder.encode(password), role, now()));
    }

    @Transactional
    public TokenResponse register(RegisterRequest req) {
        return tokenFor(create(req.name(), req.email(), req.password(), "VIEWER"));
    }

    /** The gateway's check: signature and expiry, plus the account still being active and the token not revoked. */
    @Transactional(readOnly = true)
    public Identity validate(String token) {
        var jwt = tokens.read(token).orElseThrow(() -> ApiException.unauthorized("Your session has expired. Please log in again."));
        User u;
        try {
            u = users.findById(UUID.fromString(jwt.getSubject())).orElse(null);
        } catch (IllegalArgumentException e) {
            u = null;
        }
        Object ver = jwt.getClaim("ver");
        if (u == null || !u.isActive() || !(ver instanceof Number n) || n.intValue() != u.getTokenVersion())
            throw ApiException.unauthorized("Your session is no longer valid. Please log in again.");
        return new Identity(u.getId().toString(), u.getEmail(), u.getName(), u.getRole(), jwt.getExpiresAt());
    }

    User get(String id) {
        try {
            return users.findById(UUID.fromString(id)).orElseThrow(() -> ApiException.notFound("User"));
        } catch (IllegalArgumentException e) {
            throw ApiException.notFound("User");
        }
    }

    @Transactional
    public TokenResponse changePassword(String userId, PasswordChange req) {
        User u = get(userId);
        if (!encoder.matches(req.currentPassword(), u.getPasswordHash()))
            throw ApiException.invalid("currentPassword", "Current password is incorrect");
        checkPassword("newPassword", req.newPassword(), u.getEmail());
        if (encoder.matches(req.newPassword(), u.getPasswordHash()))
            throw ApiException.invalid("newPassword", "Choose a password different from the current one");
        u.changePassword(encoder.encode(req.newPassword()));
        users.flush();
        return tokenFor(u);
    }

    @Transactional(readOnly = true)
    public List<UserView> list() {
        return users.findAllByOrderByCreatedAtAsc().stream().map(UserView::of).toList();
    }

    @Transactional
    public UserView update(String actorId, String id, UpdateUserRequest req) {
        User u = get(id);
        boolean self = u.getId().toString().equals(actorId);
        boolean losesAdmin = u.getRole().equals("ADMIN") && u.isActive()
                && ((req.role() != null && !req.role().equals("ADMIN")) || Boolean.FALSE.equals(req.active()));
        if (losesAdmin && self) throw ApiException.conflict("cannot_demote_self", "You can't remove your own admin access", req.role() != null ? "role" : "active");
        if (losesAdmin && users.countByRoleAndActiveTrue("ADMIN") <= 1)
            throw ApiException.conflict("last_admin", "Carenet needs at least one active administrator", req.role() != null ? "role" : "active");
        if (req.name() != null) {
            if (req.name().isBlank()) throw ApiException.invalid("name", "Name is required");
            u.setName(req.name().trim());
        }
        if (req.role() != null) u.changeRole(req.role());
        if (req.active() != null) u.setActive(req.active());
        if (req.password() != null && !req.password().isEmpty()) {
            checkPassword("password", req.password(), u.getEmail());
            u.changePassword(encoder.encode(req.password()));
        }
        return UserView.of(u);
    }
}
