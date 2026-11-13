package app.carenet.patient;

import app.carenet.contracts.events.PatientEvent;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Builds protobuf patient events and puts them in the outbox (inside the caller's transaction). */
@Component
public class Events {
    private final OutboxRepository outbox;
    private final Clock clock;

    public Events(OutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    public OutboxEvent record(PatientEvent.EventType type, Patient p, String actor) {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(clock);
        var b = PatientEvent.newBuilder()
                .setEventId(id.toString())
                .setType(type)
                .setPatientId(p.getId().toString())
                .setName(p.getName())
                .setEmail(p.getEmail())
                .setOccurredAt(now.toInstant().toString())
                .setDateOfBirth(p.getDateOfBirth().toString());
        if (actor != null) b.setActor(actor);
        if (p.getGender() != null) b.setGender(p.getGender());
        return outbox.save(new OutboxEvent(id, p.getId().toString(), type.name(), b.build().toByteArray(), now));
    }
}
