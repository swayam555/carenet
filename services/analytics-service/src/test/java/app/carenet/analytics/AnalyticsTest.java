package app.carenet.analytics;

import app.carenet.contracts.events.PatientEvent;
import app.carenet.contracts.events.PatientEvent.EventType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;

import java.time.*;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "carenet.listen=false")
@AutoConfigureMockMvc
class AnalyticsTest {
    /** "Now" is 13 Nov 2026, 10:00 in India. */
    static final Instant NOW = ZonedDateTime.of(2026, 11, 13, 10, 0, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant();

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
    }

    @Autowired
    EventIntake intake;
    @Autowired
    MockMvc mvc;
    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.junit.jupiter.api.BeforeEach
    void clean() {
        jdbc.update("delete from seen_event");
        jdbc.update("delete from patient_profile");
        jdbc.update("delete from rejected_message");
    }

    static byte[] event(String id, EventType type, String patient, String dob, String gender, String actor, Instant at) {
        return PatientEvent.newBuilder().setEventId(id).setType(type).setPatientId(patient).setName("Secret Name").setEmail("secret@example.com")
                .setDateOfBirth(dob).setGender(gender).setActor(actor).setOccurredAt(at.toString()).build().toByteArray();
    }

    @Test
    void buildsStatisticsWithoutKeepingIdentities() throws Exception {
        String p1 = UUID.randomUUID().toString(), p2 = UUID.randomUUID().toString(), p3 = UUID.randomUUID().toString();
        Instant yesterdayLateIst = ZonedDateTime.of(2026, 11, 12, 23, 30, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant(); // 18:00 UTC on the 12th
        assertEquals(EventIntake.Outcome.STORED, intake.accept(event("e1", EventType.PATIENT_CREATED, p1, "1990-05-15", "FEMALE", "staff@c.in", yesterdayLateIst), "t"));
        intake.accept(event("e2", EventType.PATIENT_CREATED, p2, "1950-01-01", "MALE", "staff@c.in", NOW.minusSeconds(3600)), "t");
        intake.accept(event("e3", EventType.PATIENT_CREATED, p3, "2015-03-03", "", "admin@c.in", NOW.minusSeconds(60)), "t");
        intake.accept(event("e4", EventType.PATIENT_UPDATED, p1, "1990-05-15", "OTHER", "admin@c.in", NOW.minusSeconds(30)), "t");
        intake.accept(event("e5", EventType.PATIENT_DELETED, p2, "1950-01-01", "MALE", "admin@c.in", NOW.minusSeconds(10)), "t");
        // redelivery
        assertEquals(EventIntake.Outcome.DUPLICATE, intake.accept(event("e1", EventType.PATIENT_CREATED, p1, "1990-05-15", "FEMALE", "staff@c.in", yesterdayLateIst), "t"));
        // garbage
        assertEquals(EventIntake.Outcome.REJECTED, intake.accept("not protobuf at all".getBytes(), "t-0@7"));
        assertEquals(EventIntake.Outcome.REJECTED, intake.accept(new byte[0], "t-0@8"));

        mvc.perform(get("/analytics/summary").param("days", "7").header("X-User-Id", "u").header("X-User-Role", "VIEWER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.currentPatients").value(2))
                .andExpect(jsonPath("$.totals.registered").value(3))
                .andExpect(jsonPath("$.totals.updated").value(1))
                .andExpect(jsonPath("$.totals.removed").value(1))
                .andExpect(jsonPath("$.totals.eventsProcessed").value(5))
                .andExpect(jsonPath("$.totals.rejectedMessages").value(2))
                .andExpect(jsonPath("$.daily.length()").value(7))
                .andExpect(jsonPath("$.daily[5].date").value("2026-11-12"))
                .andExpect(jsonPath("$.daily[5].registered").value(1))   // 23:30 IST counts on the 12th, not the 13th
                .andExpect(jsonPath("$.daily[6].registered").value(2))
                .andExpect(jsonPath("$.daily[6].removed").value(1))
                .andExpect(jsonPath("$.registeredInPeriod").value(3))
                .andExpect(jsonPath("$.ageBands['0-17']").value(1))
                .andExpect(jsonPath("$.ageBands['35-49']").value(1))
                .andExpect(jsonPath("$.ageBands['65+']").value(0))       // removed patients don't count
                .andExpect(jsonPath("$.gender.OTHER").value(1))          // latest update wins
                .andExpect(jsonPath("$.gender.UNDISCLOSED").value(1))
                .andExpect(jsonPath("$.topStaff[0].actor").value("staff@c.in"))
                .andExpect(jsonPath("$.topStaff[0].registered").value(2))
                .andExpect(jsonPath("$.recent[0].type").value("PATIENT_DELETED"))
                .andExpect(content().string(not(containsString("Secret Name"))))
                .andExpect(content().string(not(containsString("secret@example.com"))));
    }

    @Test
    void lateUpdatesDoNotOverwriteNewerOnes() {
        String p = UUID.randomUUID().toString();
        intake.accept(event("l1", EventType.PATIENT_CREATED, p, "1980-01-01", "FEMALE", "a", NOW.minusSeconds(100)), "t");
        intake.accept(event("l2", EventType.PATIENT_UPDATED, p, "1980-01-01", "MALE", "a", NOW.minusSeconds(10)), "t");
        intake.accept(event("l3", EventType.PATIENT_UPDATED, p, "1980-01-01", "OTHER", "a", NOW.minusSeconds(50)), "t"); // arrives late
        // deleted before created arrives
        String q = UUID.randomUUID().toString();
        intake.accept(event("l4", EventType.PATIENT_DELETED, q, "1980-01-01", "", "a", NOW.minusSeconds(5)), "t");
        assertEquals(EventIntake.Outcome.STORED, intake.accept(event("l5", EventType.PATIENT_CREATED, q, "1980-01-01", "", "a", NOW.minusSeconds(20)), "t"));
        var t = jdbc;
        assertEquals("MALE", t.queryForObject("select gender from patient_profile where patient_id = ?", String.class, p));
        assertEquals(1L, t.queryForObject("select count(*) from patient_profile where patient_id = ? and removed_at is not null", Long.class, q));
    }

    @Test
    void needsACallerAndSaneDays() throws Exception {
        mvc.perform(get("/analytics/summary")).andExpect(status().isUnauthorized());
        mvc.perform(get("/analytics/summary").param("days", "0").header("X-User-Id", "u").header("X-User-Role", "STAFF"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.days").exists());
    }
}
