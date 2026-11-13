package app.carenet.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checks the bearer token with auth-service (GET /auth/validate) before a request reaches a service, then passes
 * the caller on as X-User-Id / X-User-Email / X-User-Role. Good answers are cached briefly (by token hash) so a burst
 * of requests costs one call; a revoked token therefore keeps working for at most carenet.token-cache-seconds.
 */
@Component
public class AuthCheckGatewayFilterFactory extends AbstractGatewayFilterFactory<Object> {
    private static final Logger log = LoggerFactory.getLogger(AuthCheckGatewayFilterFactory.class);

    record Identity(String userId, String email, String role, long cachedUntil) {}

    private final WebClient auth;
    private final long cacheMs;
    private final Map<String, Identity> cache = new ConcurrentHashMap<>();

    public AuthCheckGatewayFilterFactory(@Value("${carenet.auth-url}") String authUrl,
                                         @Value("${carenet.token-cache-seconds:15}") long cacheSeconds) {
        super(Object.class);
        this.auth = WebClient.builder().baseUrl(authUrl)
                .clientConnector(new org.springframework.http.client.reactive.ReactorClientHttpConnector(
                        reactor.netty.http.client.HttpClient.create().resolver(io.netty.resolver.DefaultAddressResolverGroup.INSTANCE)))
                .build();
        this.cacheMs = Math.max(0, cacheSeconds) * 1000;
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    Mono<Identity> validate(String header) {
        String key = hash(header);
        Identity hit = cache.get(key);
        long now = System.currentTimeMillis();
        if (hit != null && hit.cachedUntil() > now) return Mono.just(hit);
        return auth.get().uri("/auth/validate").header(HttpHeaders.AUTHORIZATION, header)
                .retrieve().bodyToMono(Map.class)
                .timeout(Duration.ofSeconds(4))
                .map(m -> {
                    Identity id = new Identity(String.valueOf(m.get("userId")), String.valueOf(m.get("email")), String.valueOf(m.get("role")),
                            System.currentTimeMillis() + cacheMs);
                    if (cacheMs > 0) {
                        if (cache.size() > 10_000) cache.entrySet().removeIf(e -> e.getValue().cachedUntil() < System.currentTimeMillis());
                        cache.put(key, id);
                    }
                    return id;
                });
    }

    @Override
    public GatewayFilter apply(Object config) {
        return (exchange, chain) -> {
            String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7) || header.length() < 12)
                return Json.error(exchange, HttpStatus.UNAUTHORIZED, "unauthorized", "Please log in");
            // Only the token check is handled here; failures further down the chain belong to EdgeErrors.
            Mono<Object> checked = validate(header).cast(Object.class).onErrorResume(e -> Mono.just(e));
            return checked.flatMap(r -> {
                if (r instanceof Identity id)
                    return chain.filter(exchange.mutate().request(req -> req.headers(h -> {
                        h.set("X-User-Id", id.userId());
                        h.set("X-User-Email", id.email());
                        h.set("X-User-Role", id.role());
                        h.remove(HttpHeaders.AUTHORIZATION); // services behind the gateway never see the token
                    })).build());
                if (r instanceof WebClientResponseException w && w.getStatusCode().value() == 401)
                    return Json.error(exchange, HttpStatus.UNAUTHORIZED, "unauthorized", "Your session has expired. Please log in again.");
                return unavailable(exchange, (Throwable) r);
            });
        };
    }

    private Mono<Void> unavailable(org.springframework.web.server.ServerWebExchange exchange, Throwable e) {
        log.warn("auth-service check failed: {}", e.toString());
        return Json.error(exchange, HttpStatus.SERVICE_UNAVAILABLE, "auth_unavailable", "Sign-in is temporarily unavailable. Try again shortly.");
    }
}
