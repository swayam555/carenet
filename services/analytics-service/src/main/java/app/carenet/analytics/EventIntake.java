package app.carenet.analytics;

import app.carenet.contracts.events.PatientEvent;
import com.google.protobuf.InvalidProtocolBufferException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * Turns patient events into statistics. Its own consumer group ("analytics"), so it sees every event regardless of
 * other consumers. Repeats are dropped by event id; messages that aren't valid events are recorded and skipped.
 */
@Service
public class EventIntake {
    private static final Logger log = LoggerFactory.getLogger(EventIntake.class);
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public EventIntake(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @KafkaListener(topics = "${carenet.topic}", autoStartup = "${carenet.listen:true}")
    public void onMessage(ConsumerRecord<String, byte[]> record) {
        accept(record.value(), record.topic() + "-" + record.partition() + "@" + record.offset());
    }

    public enum Outcome { STORED, DUPLICATE, REJECTED }

    @Transactional
    public Outcome accept(byte[] bytes, String where) {
        Instant now = clock.instant();
        PatientEvent e;
        try {
            if (bytes == null || bytes.length == 0) throw new InvalidProtocolBufferException("empty message");
            e = PatientEvent.parseFrom(bytes);
            if (e.getEventId().isEmpty() || e.getPatientId().isEmpty() || e.getType() == PatientEvent.EventType.EVENT_TYPE_UNSPECIFIED)
                throw new InvalidProtocolBufferException("missing event id, patient id or type");
        } catch (InvalidProtocolBufferException ex) {
            return reject(where, ex.getMessage(), now);
        }
        Instant at;
        try {
            at = Instant.parse(e.getOccurredAt());
        } catch (DateTimeParseException ex) {
            at = now;
        }
        int inserted = jdbc.update("""
                insert into seen_event (event_id, event_type, patient_id, actor, occurred_at, received_at)
                select ?, ?, ?, ?, ?, ? where not exists (select 1 from seen_event where event_id = ?)""",
                e.getEventId(), e.getType().name(), e.getPatientId(), e.getActor().isEmpty() ? null : e.getActor(),
                Timestamp.from(at), Timestamp.from(now), e.getEventId());
        if (inserted == 0) return Outcome.DUPLICATE;

        Integer birthYear = null;
        if (e.getDateOfBirth().length() >= 4) {
            try {
                birthYear = Integer.parseInt(e.getDateOfBirth().substring(0, 4));
            } catch (NumberFormatException ignored) {
                // leave unknown
            }
        }
        String gender = e.getGender().isEmpty() ? null : e.getGender();
        switch (e.getType()) {
            case PATIENT_CREATED, PATIENT_UPDATED -> {
                int n = jdbc.update("update patient_profile set gender = ?, birth_year = ?, last_event_at = ? where patient_id = ? and last_event_at <= ?",
                        gender, birthYear, Timestamp.from(at), e.getPatientId(), Timestamp.from(at));
                if (n == 0 && jdbc.queryForObject("select count(*) from patient_profile where patient_id = ?", Long.class, e.getPatientId()) == 0)
                    jdbc.update("insert into patient_profile (patient_id, gender, birth_year, registered_at, last_event_at) values (?, ?, ?, ?, ?)",
                            e.getPatientId(), gender, birthYear, Timestamp.from(at), Timestamp.from(at));
            }
            case PATIENT_DELETED -> {
                int n = jdbc.update("update patient_profile set removed_at = ?, last_event_at = ? where patient_id = ?",
                        Timestamp.from(at), Timestamp.from(at), e.getPatientId());
                if (n == 0) // deleted before we saw it created (or events arrived out of order)
                    jdbc.update("insert into patient_profile (patient_id, gender, birth_year, registered_at, removed_at, last_event_at) values (?, ?, ?, ?, ?, ?)",
                            e.getPatientId(), gender, birthYear, Timestamp.from(at), Timestamp.from(at), Timestamp.from(at));
            }
            default -> { }
        }
        log.debug("stored {} for patient {}", e.getType(), e.getPatientId());
        return Outcome.STORED;
    }

    private Outcome reject(String where, String reason, Instant now) {
        log.warn("Skipping message {} that is not a valid patient event: {}", where, reason);
        jdbc.update("insert into rejected_message (topic_part, reason, received_at) values (?, ?, ?)",
                where, reason == null ? "unreadable" : reason.substring(0, Math.min(300, reason.length())), Timestamp.from(now));
        return Outcome.REJECTED;
    }
}
