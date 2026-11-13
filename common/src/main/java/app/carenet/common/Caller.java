package app.carenet.common;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Set;

/**
 * Who is calling, as established by the gateway. The gateway validates the bearer token with auth-service,
 * removes any X-User-* headers the client sent, and sets these. Services behind it are not published outside
 * the private network, so they trust these headers.
 */
public record Caller(String userId, String email, String role) {
    public static final String ID = "X-User-Id", EMAIL = "X-User-Email", ROLE = "X-User-Role";
    public static final Set<String> ROLES = Set.of("ADMIN", "STAFF", "VIEWER");

    public static Caller from(HttpServletRequest req) {
        String id = req.getHeader(ID), role = req.getHeader(ROLE);
        if (id == null || id.isBlank() || role == null || !ROLES.contains(role)) throw ApiException.unauthorized("Please log in");
        String email = req.getHeader(EMAIL);
        return new Caller(id, email == null ? "" : email, role);
    }

    public boolean canWrite() { return role.equals("ADMIN") || role.equals("STAFF"); }

    public boolean isAdmin() { return role.equals("ADMIN"); }

    public Caller requireWrite() {
        if (!canWrite()) throw ApiException.forbidden("Your role (" + role.toLowerCase() + ") can only view records");
        return this;
    }

    public Caller requireAdmin() {
        if (!isAdmin()) throw ApiException.forbidden("Only administrators can do this");
        return this;
    }
}
