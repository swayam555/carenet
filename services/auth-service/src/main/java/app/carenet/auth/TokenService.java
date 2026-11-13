package app.carenet.auth;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** HS256 tokens. Subject = user id; also carries email, name, role and the user's token version. */
@Service
public class TokenService {
    public static final String ISSUER = "carenet-auth";
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final Duration lifetime;
    private final Clock clock;

    public TokenService(JwtEncoder encoder, JwtDecoder decoder, AuthProperties props, Clock clock) {
        this.encoder = encoder;
        this.decoder = decoder;
        this.lifetime = Duration.ofMinutes(Math.max(1, props.tokenMinutes()));
        this.clock = clock;
    }

    public record Issued(String token, Instant expiresAt) {}

    public Issued issue(User user) {
        Instant now = clock.instant();
        Instant exp = now.plus(lifetime);
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(user.getId().toString())
                .issuedAt(now)
                .expiresAt(exp)
                .claim("email", user.getEmail())
                .claim("name", user.getName())
                .claim("role", user.getRole())
                .claim("ver", user.getTokenVersion())
                .build();
        return new Issued(encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue(), exp);
    }

    /** The decoded token if its signature, expiry and issuer are good; empty otherwise. */
    public Optional<Jwt> read(String token) {
        try {
            Jwt jwt = decoder.decode(token);
            return ISSUER.equals(jwt.getClaimAsString("iss")) ? Optional.of(jwt) : Optional.empty();
        } catch (JwtException e) {
            return Optional.empty();
        }
    }
}
