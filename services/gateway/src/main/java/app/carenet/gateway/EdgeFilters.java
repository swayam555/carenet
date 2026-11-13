package app.carenet.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.WebFilter;

import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Configuration
public class EdgeFilters {

    /**
     * Nobody outside may claim an identity: X-User-* headers from clients are dropped before anything else runs.
     * X-Forwarded-For is replaced with the address the gateway actually sees, so auth-service's per-client login
     * limits can't be dodged by sending a made-up header.
     */
    @Bean
    GlobalFilter stripIdentityHeaders() {
        return new OrderedStrip();
    }

    static class OrderedStrip implements GlobalFilter, Ordered {
        @Override
        public reactor.core.publisher.Mono<Void> filter(org.springframework.web.server.ServerWebExchange exchange,
                                                        org.springframework.cloud.gateway.filter.GatewayFilterChain chain) {
            InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
            String client = remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
            return chain.filter(exchange.mutate().request(r -> r.headers(h -> {
                h.remove("X-User-Id");
                h.remove("X-User-Email");
                h.remove("X-User-Role");
                h.set("X-Forwarded-For", client);
            })).build());
        }

        @Override
        public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }
    }

    /** A per-address sliding-minute limit on /api and /auth, so one client can't flood the services. */
    @Bean
    @Order(-10)
    WebFilter rateLimit(@Value("${carenet.requests-per-minute:600}") int perMinute) {
        Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();
        return (exchange, chain) -> {
            String path = exchange.getRequest().getPath().value();
            if (!path.startsWith("/api/") && !path.startsWith("/auth/")) return chain.filter(exchange);
            InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
            String key = remote == null ? "unknown" : remote.getAddress().getHostAddress();
            long now = System.currentTimeMillis();
            Deque<Long> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
            long wait = 0;
            synchronized (q) {
                while (!q.isEmpty() && now - q.peekFirst() >= 60_000) q.pollFirst();
                if (q.size() >= perMinute) wait = Math.max(1, (60_000 - (now - q.peekFirst()) + 999) / 1000);
                else q.addLast(now);
            }
            if (hits.size() > 50_000) hits.entrySet().removeIf(e -> e.getValue().isEmpty());
            if (wait > 0) {
                exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, String.valueOf(wait));
                return Json.error(exchange, HttpStatus.TOO_MANY_REQUESTS, "rate_limited", "Too many requests. Slow down and try again in " + wait + " seconds.");
            }
            return chain.filter(exchange);
        };
    }

    /** Security headers for the console and API responses. */
    @Bean
    @Order(-20)
    WebFilter securityHeaders() {
        return (exchange, chain) -> {
            exchange.getResponse().beforeCommit(() -> {
                HttpHeaders h = exchange.getResponse().getHeaders();
                h.set("X-Content-Type-Options", "nosniff");
                h.set("X-Frame-Options", "DENY");
                h.set("Referrer-Policy", "no-referrer");
                h.set("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
                String path = exchange.getRequest().getPath().value();
                if (path.startsWith("/api/") || path.startsWith("/auth/")) h.setCacheControl("no-store");
                else if (h.getCacheControl() == null) h.setCacheControl("no-cache"); // console files aren't fingerprinted: always revalidate
                return reactor.core.publisher.Mono.empty();
            });
            return chain.filter(exchange);
        };
    }
}
