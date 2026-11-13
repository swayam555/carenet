package app.carenet.gateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"carenet.token-cache-seconds=30", "carenet.requests-per-minute=1000"})
class GatewayTest {
    static final Upstream UP;

    static {
        try {
            UP = new Upstream();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("AUTH_SERVICE_URL", UP::url);
        r.add("PATIENT_SERVICE_URL", UP::url);
        r.add("ANALYTICS_SERVICE_URL", () -> "http://127.0.0.1:1"); // nothing listens here
        r.add("NOTIFICATION_SERVICE_URL", UP::url);
    }

    @LocalServerPort
    int port;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void reset() {
        UP.authBroken = false;
    }

    HttpResponse<String> get(String path, String... headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (headers.length > 0) b.headers(headers);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void apiNeedsAToken() throws Exception {
        var r = get("/api/patients");
        assertEquals(401, r.statusCode());
        assertTrue(r.body().contains("\"error\":\"unauthorized\""), r.body());
        assertEquals(401, get("/api/patients", "Authorization", "Bearer wrong-token-999").statusCode());
        assertEquals(401, get("/api/analytics/summary", "Authorization", "Basic abc").statusCode());
    }

    @Test
    void validTokensBecomeTrustedIdentityHeaders() throws Exception {
        var r = get("/api/patients?q=asha", "Authorization", "Bearer good-token-123", "X-User-Role", "ADMIN", "X-User-Id", "evil");
        assertEquals(200, r.statusCode(), r.body());
        assertEquals("{\"path\":\"/patients?q=asha\"}", r.body());
        var h = UP.lastHeaders.get("/patients?q=asha");
        assertEquals("STAFF", h.get("x-user-role"));       // the client's claim was replaced
        assertEquals("u-1", h.get("x-user-id"));
        assertEquals("staff@carenet.local", h.get("x-user-email"));
        assertNull(h.get("authorization"));                 // the token stays at the edge
        assertEquals("no-store", r.headers().firstValue("Cache-Control").orElse(""));
        assertEquals(200, get("/api/notifications/stats", "Authorization", "Bearer good-token-123").statusCode());
        assertNotNull(UP.lastHeaders.get("/notifications/stats"));
    }

    @Test
    void goodAnswersAreCachedBriefly() throws Exception {
        get("/api/notifications?page=9", "Authorization", "Bearer good-token-123");
        int before = UP.validations.get();
        for (int i = 0; i < 5; i++) get("/api/notifications?page=" + i, "Authorization", "Bearer good-token-123");
        assertEquals(before, UP.validations.get());
    }

    @Test
    void authOutageIsA503NotA401() throws Exception {
        UP.authBroken = true;
        var r = get("/api/patients", "Authorization", "Bearer some-other-token-1");
        assertEquals(503, r.statusCode());
        assertTrue(r.body().contains("auth_unavailable"));
    }

    @Test
    void authRoutesPassThroughButIdentityHeadersAreStripped() throws Exception {
        var r = get("/auth/config", "X-User-Role", "ADMIN", "X-Forwarded-For", "6.6.6.6");
        assertEquals(200, r.statusCode());
        assertNull(UP.lastHeaders.get("/auth/config").get("x-user-role"));
        assertTrue(UP.lastHeaders.get("/auth/config").get("x-forwarded-for").matches("127\\.0\\.0\\.1(,127\\.0\\.0\\.1)?"), UP.lastHeaders.get("/auth/config").get("x-forwarded-for")); // a spoofed client address is replaced
    }

    @Test
    void aDownServiceIsA503AndUnknownPathsA404() throws Exception {
        var r = get("/api/patients", "Authorization", "Bearer good-token-123");
        assertEquals(200, r.statusCode());
        // analytics points at a closed port in this test
        var down = get("/api/analytics/summary", "Authorization", "Bearer good-token-123");
        assertEquals(503, down.statusCode(), down.body());
        assertTrue(down.body().contains("service_unavailable"));
        var none = get("/api/nothing-here", "Authorization", "Bearer good-token-123");
        assertEquals(404, none.statusCode());
        assertTrue(none.body().contains("not_found"), none.body());
    }

    @Test
    void consoleIsServedWithSecurityHeaders() throws Exception {
        var r = get("/");
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("Carenet"));
        assertTrue(r.headers().firstValue("Content-Security-Policy").orElse("").contains("frame-ancestors 'none'"));
        assertEquals("DENY", r.headers().firstValue("X-Frame-Options").orElse(""));
        assertEquals(200, get("/actuator/health").statusCode());
    }
}
