package app.carenet.notification;

import app.carenet.contracts.events.PatientEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Without SMTP settings nothing is sent, but every message is still recorded and visible in the console. */
@SpringBootTest(properties = {"carenet.listen=false", "spring.datasource.url=jdbc:h2:mem:nosmtp;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
class NoSmtpTest {
    @Autowired
    Notifier notifier;
    @Autowired
    Mailer mailer;

    @Test
    void messagesAreLogged() {
        assertFalse(mailer.enabled());
        byte[] e = PatientEvent.newBuilder().setEventId("x1").setType(PatientEvent.EventType.PATIENT_CREATED).setPatientId(UUID.randomUUID().toString())
                .setName("Kiran").setEmail("kiran@example.com").build().toByteArray();
        assertEquals("LOGGED", notifier.handle(e).orElseThrow().getStatus());
    }
}
