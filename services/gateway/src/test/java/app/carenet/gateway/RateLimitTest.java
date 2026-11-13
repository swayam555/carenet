package app.carenet.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "carenet.requests-per-minute=5")
class RateLimitTest {
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("AUTH_SERVICE_URL", GatewayTest.UP::url);
    }

    @LocalServerPort
    int port;

    @Test
    void floodsGetA429WithRetryAfter() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        int last = 0;
        HttpResponse<String> r = null;
        for (int i = 0; i < 6; i++) {
            r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/auth/config")).build(), HttpResponse.BodyHandlers.ofString());
            last = r.statusCode();
        }
        assertEquals(429, last);
        assertTrue(r.headers().firstValue("Retry-After").isPresent());
        assertTrue(r.body().contains("rate_limited"));
        // the console itself is not limited
        assertEquals(200, http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(), HttpResponse.BodyHandlers.ofString()).statusCode());
    }
}
