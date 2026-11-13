package app.carenet.auth;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts failed logins per (client, email) and per client in a sliding window. Too many failures lock that pair
 * (and, at ten times the limit, the whole client) until the window passes. A successful login clears the pair.
 */
@Component
public class LoginLimiter {
    private final Map<String, Deque<Long>> failures = new ConcurrentHashMap<>();
    private final int limit;
    private final long windowMs;
    private final Clock clock;

    public LoginLimiter(AuthProperties props, Clock clock) {
        this.limit = Math.max(1, props.loginAttempts());
        this.windowMs = Math.max(1, props.loginWindowSeconds()) * 1000L;
        this.clock = clock;
    }

    private long wait(String key, int max) {
        Deque<Long> q = failures.get(key);
        if (q == null) return 0;
        long now = clock.millis();
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() >= windowMs) q.pollFirst();
            if (q.size() < max) return 0;
            return Math.max(1, (windowMs - (now - q.peekFirst()) + 999) / 1000);
        }
    }

    /** @return seconds to wait, or 0 if a login attempt is allowed now. */
    public long blockedFor(String client, String email) {
        return Math.max(wait(client + "|" + email, limit), wait(client, limit * 10));
    }

    public void failed(String client, String email) {
        long now = clock.millis();
        for (String k : new String[]{client + "|" + email, client}) {
            Deque<Long> q = failures.computeIfAbsent(k, x -> new ArrayDeque<>());
            synchronized (q) { q.addLast(now); }
        }
        if (failures.size() > 20_000) failures.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    public void succeeded(String client, String email) {
        failures.remove(client + "|" + email);
    }
}
