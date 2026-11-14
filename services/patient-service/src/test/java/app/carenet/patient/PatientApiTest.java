package app.carenet.patient;

import app.carenet.contracts.events.PatientEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"carenet.outbox.sweep-ms=3600000", "carenet.billing.retry-ms=3600000", "carenet.billing.deadline-ms=1500"})
@AutoConfigureMockMvc
class PatientApiTest {
    static final FakeBilling BILLING = new FakeBilling();

    /** Records what would have gone to Kafka; set {@code failing} to simulate a broker outage. */
    static class RecordingSink implements EventSink {
        final List<PatientEvent> sent = new CopyOnWriteArrayList<>();
        volatile boolean failing;

        @Override
        public void send(String key, byte[] payload) throws Exception {
            if (failing) throw new IllegalStateException("broker unavailable");
            PatientEvent e = PatientEvent.parseFrom(payload);
            assertEquals(e.getPatientId(), key);
            sent.add(e);
        }

        List<PatientEvent> forPatient(String id) {
            return sent.stream().filter(e -> e.getPatientId().equals(id)).toList();
        }
    }

    @TestConfiguration
    static class Sinks {
        @Bean
        @Primary
        RecordingSink recordingSink() { return new RecordingSink(); }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("carenet.billing.address", () -> "127.0.0.1");
        r.add("carenet.billing.port", BILLING::port);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    RecordingSink sink;
    @Autowired
    OutboxPublisher publisher;

    @BeforeEach
    void reset() {
        BILLING.down = false;
        sink.failing = false;
        publisher.flush();
    }

    static MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder b) {
        return b.header("X-User-Id", UUID.randomUUID().toString()).header("X-User-Email", role.toLowerCase() + "@carenet.local").header("X-User-Role", role);
    }

    static String body(String name, String email) {
        return """
                {"name":"%s","email":"%s","phone":"+91 98765 43210","gender":"FEMALE","dateOfBirth":"1990-05-15",
                 "address":"12 MG Road, Pune","registeredDate":"2026-11-01","notes":"Allergic to penicillin"}""".formatted(name, email);
    }

    ResultActions create(String role, String body) throws Exception {
        return mvc.perform(as(role, post("/patients")).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    JsonNode created(String name) throws Exception {
        String email = name.toLowerCase().replace(' ', '.') + "." + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return json.readTree(create("STAFF", body(name, email)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    List<PatientEvent> awaitEvents(String id, int n) throws InterruptedException {
        for (int i = 0; i < 100 && sink.forPatient(id).size() < n; i++) Thread.sleep(30);
        return sink.forPatient(id);
    }

    @Test
    void registeringOpensBillingAndPublishesAnEvent() throws Exception {
        String email = "asha." + UUID.randomUUID().toString().substring(0, 6) + "@Example.com";
        String res = create("STAFF", body("Asha Verma", email)).andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("/api/patients/")))
                .andExpect(jsonPath("$.email").value(email.toLowerCase()))
                .andExpect(jsonPath("$.billing.status").value("ACTIVE"))
                .andExpect(jsonPath("$.billing.accountNumber", matchesPattern("CN-\\d{6}")))
                .andExpect(jsonPath("$.age").isNumber())
                .andExpect(jsonPath("$.createdBy").value("staff@carenet.local"))
                .andReturn().getResponse().getContentAsString();
        String id = json.readTree(res).get("id").asString();
        assertEquals("Asha Verma <" + email.toLowerCase() + ">", BILLING.holders.get(id));
        List<PatientEvent> events = awaitEvents(id, 1);
        assertEquals(1, events.size());
        PatientEvent e = events.getFirst();
        assertEquals(PatientEvent.EventType.PATIENT_CREATED, e.getType());
        assertEquals("Asha Verma", e.getName());
        assertEquals("staff@carenet.local", e.getActor());
        assertEquals("1990-05-15", e.getDateOfBirth());
        assertFalse(e.getEventId().isEmpty());
        mvc.perform(as("VIEWER", get("/patients/" + id))).andExpect(status().isOk()).andExpect(jsonPath("$.notes").value("Allergic to penicillin"));
    }

    @Test
    void validation() throws Exception {
        create("STAFF", "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.name").value("Name is required"))
                .andExpect(jsonPath("$.fields.email").exists()).andExpect(jsonPath("$.fields.address").exists())
                .andExpect(jsonPath("$.fields.dateOfBirth").exists()).andExpect(jsonPath("$.fields.registeredDate").value("Registered date is required"));
        create("STAFF", body("X", "bad-email").replace("+91 98765 43210", "call me")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.email").value("Enter a valid email address")).andExpect(jsonPath("$.fields.phone").exists());
        create("STAFF", body("X", "d@x.io").replace("1990-05-15", "15/05/1990")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.dateOfBirth").value("Use a real date in YYYY-MM-DD form"));
        create("STAFF", body("X", "d@x.io").replace("1990-05-15", "2999-01-01")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.dateOfBirth").value("Date of birth can't be in the future"));
        create("STAFF", body("X", "d@x.io").replace("2026-11-01", "1980-01-01")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.registeredDate").value("Registered date can't be before the date of birth"));
        create("STAFF", body("X", "d@x.io").replace("2026-11-01", "2999-01-01")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.registeredDate").exists());
        create("STAFF", body("X".repeat(101), "d@x.io")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.name").exists());
        create("STAFF", body("X", "d@x.io").replace("FEMALE", "ROBOT")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.gender").exists());
        mvc.perform(as("STAFF", get("/patients/not-a-uuid"))).andExpect(status().isBadRequest());
        mvc.perform(as("STAFF", get("/patients/" + UUID.randomUUID()))).andExpect(status().isNotFound());
    }

    @Test
    void emailsAreUniqueIgnoringCase() throws Exception {
        String email = "dup." + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        create("STAFF", body("One", email)).andExpect(status().isCreated());
        create("STAFF", body("Two", email.toUpperCase())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("email_taken")).andExpect(jsonPath("$.fields.email").exists());
    }

    @Test
    void rolesAreEnforced() throws Exception {
        mvc.perform(get("/patients")).andExpect(status().isUnauthorized());
        mvc.perform(get("/patients").header("X-User-Id", "x").header("X-User-Role", "ROOT")).andExpect(status().isUnauthorized());
        create("VIEWER", body("V", "v@x.io")).andExpect(status().isForbidden()).andExpect(jsonPath("$.message", containsString("viewer")));
        // the role is checked before the body: a viewer gets 403, not the validation rules, and no login gets 401
        create("VIEWER", "{}").andExpect(status().isForbidden());
        mvc.perform(post("/patients").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(as("VIEWER", post("/patients/system/retry"))).andExpect(status().isForbidden());
        String id = created("Del Patient").get("id").asString();
        mvc.perform(as("VIEWER", put("/patients/" + id)).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(as("VIEWER", post("/patients/" + id + "/billing/payments")).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(as("STAFF", delete("/patients/" + id))).andExpect(status().isForbidden());
        mvc.perform(as("ADMIN", delete("/patients/" + id))).andExpect(status().isNoContent());
        mvc.perform(as("ADMIN", get("/patients/" + id))).andExpect(status().isNotFound());
        assertEquals("CLOSED", BILLING.accounts.get(id).getStatus());
        var types = awaitEvents(id, 2).stream().map(PatientEvent::getType).toList();
        assertEquals(List.of(PatientEvent.EventType.PATIENT_CREATED, PatientEvent.EventType.PATIENT_DELETED), types);
    }

    @Test
    void searchPagingAndSorting() throws Exception {
        String tag = "zq" + UUID.randomUUID().toString().substring(0, 5);
        for (String n : List.of("Charu", "Aarav", "Bela")) created(n + " " + tag);
        mvc.perform(as("VIEWER", get("/patients").param("q", tag.toUpperCase()).param("sort", "name").param("dir", "asc").param("size", "2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].name").value("Aarav " + tag)).andExpect(jsonPath("$.items[1].name").value("Bela " + tag));
        mvc.perform(as("VIEWER", get("/patients").param("q", tag).param("sort", "name").param("dir", "asc").param("size", "2").param("page", "1")))
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].name").value("Charu " + tag));
        mvc.perform(as("VIEWER", get("/patients").param("q", "100%"))).andExpect(jsonPath("$.total").value(0));
        mvc.perform(as("VIEWER", get("/patients").param("size", "500"))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.size").exists());
        mvc.perform(as("VIEWER", get("/patients").param("sort", "password"))).andExpect(status().isBadRequest());
        mvc.perform(as("VIEWER", get("/patients").param("page", "abc"))).andExpect(status().isBadRequest());
    }

    @Test
    void updatesUseVersionsAndKeepBillingInSync() throws Exception {
        JsonNode p = created("Old Name");
        String id = p.get("id").asString();
        long v = p.get("version").asLong();
        String newEmail = "new." + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        String upd = body("New Name", newEmail).replace("\"registeredDate\":\"2026-11-01\",", "").replace("}", ",\"version\":" + v + "}");
        mvc.perform(as("STAFF", put("/patients/" + id)).contentType(MediaType.APPLICATION_JSON).content(upd)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New Name")).andExpect(jsonPath("$.registeredDate").value("2026-11-01"))
                .andExpect(jsonPath("$.version").value(v + 1));
        assertEquals("New Name <" + newEmail + ">", BILLING.holders.get(id));
        // the same stale version again: conflict
        mvc.perform(as("STAFF", put("/patients/" + id)).contentType(MediaType.APPLICATION_JSON).content(upd)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("edit_conflict"));
        assertEquals(PatientEvent.EventType.PATIENT_UPDATED, awaitEvents(id, 2).get(1).getType());
    }

    @Test
    void billingOutageLeavesThePatientPendingUntilRetried() throws Exception {
        BILLING.down = true;
        String email = "pending." + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        String id = json.readTree(create("STAFF", body("Pending Patient", email)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.billing.status").value("PENDING")).andExpect(jsonPath("$.billing.accountNumber").doesNotExist())
                .andReturn().getResponse().getContentAsString()).get("id").asString();
        mvc.perform(as("STAFF", get("/patients/" + id + "/billing"))).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("billing_pending"));
        mvc.perform(as("STAFF", get("/patients/system/backlog"))).andExpect(jsonPath("$.billingTasksWaiting", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.billingTasks[*].lastError", hasItem(containsString("not reachable"))));
        BILLING.down = false;
        mvc.perform(as("STAFF", post("/patients/system/retry"))).andExpect(status().isOk());
        mvc.perform(as("STAFF", get("/patients/" + id))).andExpect(jsonPath("$.billing.status").value("ACTIVE"));
        mvc.perform(as("STAFF", get("/patients/" + id + "/billing"))).andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(0));
    }

    @Test
    void kafkaOutageKeepsEventsUntilItIsBack() throws Exception {
        sink.failing = true;
        String id = created("Queued Events").get("id").asString();
        Thread.sleep(200);
        assertTrue(sink.forPatient(id).isEmpty());
        mvc.perform(as("STAFF", get("/patients/system/backlog"))).andExpect(jsonPath("$.eventsWaiting", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.oldestWaitingEvent").isNotEmpty());
        sink.failing = false;
        mvc.perform(as("STAFF", post("/patients/system/retry"))).andExpect(jsonPath("$.eventsPublished", greaterThanOrEqualTo(1)));
        assertEquals(1, sink.forPatient(id).size());
        mvc.perform(as("STAFF", get("/patients/system/backlog"))).andExpect(jsonPath("$.eventsWaiting").value(0));
    }

    @Test
    void chargesAndPaymentsGoThroughBilling() throws Exception {
        String id = created("Billing Patient").get("id").asString();
        mvc.perform(as("STAFF", post("/patients/" + id + "/billing/charges")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Consultation\",\"amount\":800.50}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(800.50)).andExpect(jsonPath("$.entries[0].kind").value("CHARGE"));
        mvc.perform(as("STAFF", post("/patients/" + id + "/billing/payments")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"500\",\"method\":\"UPI\",\"reference\":\"UPI-77\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(300.50)).andExpect(jsonPath("$.totalPaid").value(500.00))
                .andExpect(jsonPath("$.entries[0].method").value("UPI")).andExpect(jsonPath("$.entries[0].reference").value("UPI-77"));
        mvc.perform(as("STAFF", post("/patients/" + id + "/billing/charges")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\":\"\",\"amount\":0.001}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.description").exists()).andExpect(jsonPath("$.fields.amount").exists());
        mvc.perform(as("STAFF", post("/patients/" + id + "/billing/payments")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10,\"method\":\"GOLD\"}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.method").exists());
        mvc.perform(as("VIEWER", post("/patients/" + id + "/billing/charges")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\":\"x\",\"amount\":1}")).andExpect(status().isForbidden());
        mvc.perform(as("VIEWER", get("/patients/" + id + "/billing"))).andExpect(status().isOk()).andExpect(jsonPath("$.entries.length()").value(2))
                .andExpect(jsonPath("$.accountNumber", startsWith("CN-")));
        BILLING.down = true;
        mvc.perform(as("VIEWER", get("/patients/" + id + "/billing"))).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("billing_unavailable"));
    }

    @Test
    void docsAndHealth() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/patients/v3/api-docs")).andExpect(status().isOk()).andExpect(jsonPath("$.paths['/patients']").exists());
    }
}
