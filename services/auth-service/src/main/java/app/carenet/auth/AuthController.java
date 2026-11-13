package app.carenet.auth;

import app.carenet.auth.AuthDtos.*;
import app.carenet.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private final Accounts accounts;
    private final AuthProperties props;

    public AuthController(Accounts accounts, AuthProperties props) {
        this.accounts = accounts;
        this.props = props;
    }

    /** The original client address: the gateway appends it to X-Forwarded-For. */
    static String client(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) {
            String[] parts = fwd.split(",");
            return parts[parts.length - 1].trim();
        }
        return req.getRemoteAddr();
    }

    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(accounts.login(req, client(http)));
    }

    @PostMapping("/register")
    public ResponseEntity<TokenResponse> register(@Valid @RequestBody RegisterRequest req) {
        if (!props.openSignup()) throw ApiException.forbidden("Sign-up is turned off. Ask an administrator for an account.");
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(accounts.register(req));
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        return Map.of("openSignup", props.openSignup(), "roles", List.of("ADMIN", "STAFF", "VIEWER"));
    }

    @GetMapping("/validate")
    public Identity validate(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header) {
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7) || header.length() <= 7)
            throw ApiException.unauthorized("Please log in");
        return accounts.validate(header.substring(7).trim());
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal Jwt jwt) {
        accounts.validate(jwt.getTokenValue());
        return UserView.of(accounts.get(jwt.getSubject()));
    }

    @PutMapping("/password")
    public TokenResponse password(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasswordChange req) {
        accounts.validate(jwt.getTokenValue());
        return accounts.changePassword(jwt.getSubject(), req);
    }

    @GetMapping("/users")
    public List<UserView> users(@AuthenticationPrincipal Jwt jwt) {
        accounts.validate(jwt.getTokenValue());
        return accounts.list();
    }

    @PostMapping("/users")
    public ResponseEntity<UserView> createUser(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateUserRequest req) {
        accounts.validate(jwt.getTokenValue());
        return ResponseEntity.status(HttpStatus.CREATED).body(UserView.of(accounts.create(req.name(), req.email(), req.password(), req.role())));
    }

    @PatchMapping("/users/{id}")
    public UserView updateUser(@AuthenticationPrincipal Jwt jwt, @PathVariable String id, @Valid @RequestBody UpdateUserRequest req) {
        accounts.validate(jwt.getTokenValue());
        return accounts.update(jwt.getSubject(), id, req);
    }
}
