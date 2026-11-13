package app.carenet.notification;

import app.carenet.contracts.events.PatientEvent;
import app.carenet.contracts.events.PatientEvent.EventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"carenet.listen=false", "carenet.retry-ms=3600000", "carenet.max-attempts=2", "carenet.clinic-name=Sunrise Clinic", "spring.mail.host=smtp.test"})
@AutoConfigureMockMvc
class NotificationTest {
    @MockitoBean
    JavaMailSender smtp;
    @Autowired
    Notifier notifier;
    @Autowired
    NotificationRepository repo;
    @Autowired
    MockMvc mvc;

    @BeforeEach
    void clean() {
        repo.deleteAll();
        reset(smtp);
    }

    static byte[] event(String id, EventType type, String name, String email) {
        return PatientEvent.newBuilder().setEventId(id).setType(type).setPatientId(UUID.randomUUID().toString()).setName(name).setEmail(email)
                .setOccurredAt("2026-11-13T05:00:00Z").build().toByteArray();
    }

    @Test
    void welcomesNewPatientsOnceEvenIfTheEventRepeats() {
        byte[] e = event("w1", EventType.PATIENT_CREATED, "Asha Verma", "asha@example.com");
        var n = notifier.handle(e).orElseThrow();
        assertEquals("SENT", n.getStatus());
        assertEquals("WELCOME", n.getKind());
        assertEquals("Welcome to Sunrise Clinic", n.getSubject());
        assertTrue(n.getBody().startsWith("Hello Asha,"));
        assertTrue(notifier.handle(e).isEmpty());
        var captor = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(smtp, times(1)).send(captor.capture());
        assertArrayEquals(new String[]{"asha@example.com"}, captor.getValue().getTo());
        assertEquals(1, repo.count());
    }

    @Test
    void titlesAreKeptInGreetings() {
        assertEquals("Dr. Neha Kapoor", Templates.firstName("Dr. Neha Kapoor"));
        assertEquals("Ravi", Templates.firstName("  Ravi   Kumar "));
        assertEquals("there", Templates.firstName(""));
    }

    @Test
    void updatesAndRemovalsHaveTheirOwnMessages() {
        assertEquals("DETAILS_UPDATED", notifier.handle(event("u1", EventType.PATIENT_UPDATED, "Ravi", "r@x.io")).orElseThrow().getKind());
        var closed = notifier.handle(event("d1", EventType.PATIENT_DELETED, "Ravi", "r@x.io")).orElseThrow();
        assertEquals("RECORDS_CLOSED", closed.getKind());
        assertTrue(closed.getBody().contains("billing history is kept"));
        assertTrue(notifier.handle("garbage".getBytes()).isEmpty());
        assertTrue(notifier.handle(event("n1", EventType.PATIENT_CREATED, "No Email", "")).isEmpty());
    }

    @Test
    void failedSendsAreRetriedThenGivenUp() throws Exception {
        doThrow(new MailSendException("SMTP 451 try later")).when(smtp).send(any(SimpleMailMessage.class));
        var n = notifier.handle(event("f1", EventType.PATIENT_CREATED, "Meera", "meera@example.com")).orElseThrow();
        assertEquals("FAILED", n.getStatus());
        assertEquals("SMTP 451 try later", n.getLastError());
        notifier.retryFailed();
        assertEquals("GAVE_UP", repo.findById(n.getId()).orElseThrow().getStatus());
        // a manual resend after SMTP recovers
        doNothing().when(smtp).send(any(SimpleMailMessage.class));
        mvc.perform(post("/notifications/" + n.getId() + "/resend").header("X-User-Id", "u").header("X-User-Role", "VIEWER")).andExpect(status().isForbidden());
        mvc.perform(post("/notifications/" + n.getId() + "/resend").header("X-User-Id", "u").header("X-User-Role", "STAFF"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SENT")).andExpect(jsonPath("$.attempts").value(3));
    }

    @Test
    void listingAndStats() throws Exception {
        notifier.handle(event("l1", EventType.PATIENT_CREATED, "Zoya Khan", "zoya@example.com"));
        notifier.handle(event("l2", EventType.PATIENT_CREATED, "Om Prakash", "om@example.com"));
        mvc.perform(get("/notifications").param("q", "ZOYA").header("X-User-Id", "u").header("X-User-Role", "VIEWER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].recipient").value("zoya@example.com"));
        mvc.perform(get("/notifications").param("status", "SENT").header("X-User-Id", "u").header("X-User-Role", "VIEWER"))
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(get("/notifications").param("status", "BOGUS").header("X-User-Id", "u").header("X-User-Role", "VIEWER"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/notifications/stats").header("X-User-Id", "u").header("X-User-Role", "VIEWER"))
                .andExpect(jsonPath("$.byStatus.SENT").value(2)).andExpect(jsonPath("$.smtpConfigured").value(true));
        mvc.perform(get("/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(post("/notifications/" + UUID.randomUUID() + "/resend").header("X-User-Id", "u").header("X-User-Role", "STAFF"))
                .andExpect(status().isNotFound());
    }
}
