package app.carenet.it;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs against a live stack (default http://localhost:4004, override with CARENET_URL). Uses the admin and demo
 * accounts created on first start (CARENET_DEMO_USERS=true).
 */
class CarenetEndToEndTest {
    static final String BASE = System.getenv().getOrDefault("CARENET_URL", "http://localhost:4004");
    static final String ADMIN_PASSWORD = System.getenv().getOrDefault("CARENET_ADMIN_PASSWORD", "carenet-admin");
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    static String admin, staff, viewer;

    record Res(int status, JsonNode body) {}

    static Res call(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(20)).header("Accept", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        else b.method(method, HttpRequest.BodyPublishers.noBody());
        var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : JSON.readTree(r.body()));
    }

    static String login(String email, String password) throws Exception {
        Res r = call("POST", "/auth/login", null, java.util.Map.of("email", email, "password", password));
        assertEquals(200, r.status(), () -> "login " + email + ": " + r.body());
        return r.body().get("token").asString();
    }

    /** Polls until the check passes: Kafka consumers are asynchronous. */
    static JsonNode eventually(String path, String token, Predicate<JsonNode> check) throws Exception {
        JsonNode last = null;
        for (int i = 0; i < 60; i++) {
            Res r = call("GET", path, token, null);
            last = r.body();
            if (r.status() == 200 && check.test(last)) return last;
            Thread.sleep(500);
        }
        fail("Condition not met for " + path + "; last answer: " + last);
        return null;
    }

    @BeforeAll
    static void signIn() throws Exception {
        admin = login("admin@carenet.local", ADMIN_PASSWORD);
        staff = login("staff@carenet.local", "carenet-demo");
        viewer = login("viewer@carenet.local", "carenet-demo");
    }

    static java.util.Map<String, Object> patient(String name, String email) {
        return java.util.Map.of("name", name, "email", email, "phone", "+91 98200 11223", "gender", "FEMALE",
                "dateOfBirth", "1988-02-29", "address", "4 Lake View, Bengaluru", "registeredDate", "2026-11-10");
    }

    @Test
    void theGatewayGuardsEveryApi() throws Exception {
        assertEquals(401, call("GET", "/api/patients", null, null).status());
        assertEquals(401, call("GET", "/api/patients", "not-a-real-token", null).status());
        assertEquals(401, call("GET", "/api/analytics/summary", null, null).status());
        assertEquals(200, call("GET", "/api/patients", viewer, null).status());
        assertEquals(403, call("POST", "/api/patients", viewer, patient("V", "v-" + UUID.randomUUID() + "@x.io")).status());
    }

    @Test
    void aPatientsJourneyThroughEveryService() throws Exception {
        String email = "e2e-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        // patient-service + billing over gRPC
        Res created = call("POST", "/api/patients", staff, patient("Ananya Rao", email));
        assertEquals(201, created.status(), () -> String.valueOf(created.body()));
        String id = created.body().get("id").asString();
        // normally ACTIVE straight away; if billing was slow the account opens on the automatic retry
        JsonNode p = created.body().get("billing").get("status").asString().equals("ACTIVE") ? created.body()
                : eventually("/api/patients/" + id, staff, x -> x.get("billing").get("status").asString().equals("ACTIVE"));
        assertTrue(p.get("billing").get("accountNumber").asString().matches("CN-\\d{6}"));

        // billing ledger through the gateway
        assertEquals(200, call("POST", "/api/patients/" + id + "/billing/charges", staff,
                java.util.Map.of("description", "Consultation", "amount", "800.00", "idempotencyKey", "e2e-" + id)).status());
        call("POST", "/api/patients/" + id + "/billing/charges", staff,
                java.util.Map.of("description", "Consultation", "amount", "800.00", "idempotencyKey", "e2e-" + id)); // a retried click
        Res paid = call("POST", "/api/patients/" + id + "/billing/payments", staff, java.util.Map.of("amount", 500, "method", "UPI", "reference", "UPI-E2E"));
        assertEquals(200, paid.status());
        assertEquals(300.0, paid.body().get("balance").asDouble(), 0.001);
        assertEquals(2, paid.body().get("entries").size());

        // analytics consumer group
        eventually("/api/analytics/summary?days=7", viewer, s -> {
            for (JsonNode r : s.get("recent")) if (r.get("patientId").asString().equals(id)) return true;
            return false;
        });
        // notification consumer group, independently
        JsonNode mails = eventually("/api/notifications?q=" + email, viewer, n -> n.get("total").asInt() >= 1);
        assertEquals("WELCOME", mails.get("items").get(0).get("kind").asString());

        // edits are versioned
        // the version after billing opened the account: a retried open writes the row again
        long version = p.get("version").asLong();
        var update = new java.util.HashMap<>(patient("Ananya R. Rao", email));
        update.put("version", version);
        assertEquals(200, call("PUT", "/api/patients/" + id, staff, update).status());
        assertEquals(409, call("PUT", "/api/patients/" + id, staff, update).status());

        // removal: admin only, billing closed, both consumers hear about it
        assertEquals(403, call("DELETE", "/api/patients/" + id, staff, null).status());
        assertEquals(204, call("DELETE", "/api/patients/" + id, admin, null).status());
        assertEquals(404, call("GET", "/api/patients/" + id, staff, null).status());
        eventually("/api/notifications?q=" + email, viewer, n -> n.get("total").asInt() >= 3); // welcome, updated, closed
        eventually("/api/analytics/summary?days=7", viewer, s -> {
            for (JsonNode r : s.get("recent")) if (r.get("patientId").asString().equals(id) && r.get("type").asString().equals("PATIENT_DELETED")) return true;
            return false;
        });
        JsonNode backlog = call("GET", "/api/patients/system/backlog", admin, null).body();
        assertEquals(0, backlog.get("eventsWaiting").asInt(), String.valueOf(backlog));
    }

    @Test
    void roleChangesTakeEffectAcrossTheGateway() throws Exception {
        String email = "it-user-" + UUID.randomUUID().toString().substring(0, 8) + "@carenet.local";
        Res made = call("POST", "/auth/users", admin, java.util.Map.of("name", "IT Nurse", "email", email, "password", "it-nurse-pass", "role", "STAFF"));
        assertEquals(201, made.status());
        String token = login(email, "it-nurse-pass");
        assertEquals(200, call("GET", "/api/patients", token, null).status());
        assertEquals(200, call("PATCH", "/auth/users/" + made.body().get("id").asString(), admin, java.util.Map.of("active", false)).status());
        // the gateway caches good answers for up to 15 s
        int status = 0;
        for (int i = 0; i < 40 && status != 401; i++) {
            status = call("GET", "/api/patients", token, null).status();
            if (status != 401) Thread.sleep(500);
        }
        assertEquals(401, status);
    }
}
