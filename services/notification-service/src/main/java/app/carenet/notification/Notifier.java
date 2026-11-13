package app.carenet.notification;

import app.carenet.contracts.events.PatientEvent;
import com.google.protobuf.InvalidProtocolBufferException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Its own consumer group ("notifications"), separate from analytics. One email per event at most: the event id is
 * unique in the table. A failed send is retried on a timer, up to carenet.max-attempts times.
 */
@Service
public class Notifier {
    private static final Logger log = LoggerFactory.getLogger(Notifier.class);
    private final NotificationRepository repo;
    private final Templates templates;
    private final Mailer mailer;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int maxAttempts;

    public Notifier(NotificationRepository repo, Templates templates, Mailer mailer, TransactionTemplate tx, Clock clock,
                    @Value("${carenet.max-attempts:5}") int maxAttempts) {
        this.repo = repo;
        this.templates = templates;
        this.mailer = mailer;
        this.tx = tx;
        this.clock = clock;
        this.maxAttempts = maxAttempts;
    }

    @KafkaListener(topics = "${carenet.topic}", autoStartup = "${carenet.listen:true}")
    public void onMessage(ConsumerRecord<String, byte[]> record) {
        handle(record.value());
    }

    /** @return the notification created for this event, if any. */
    public Optional<Notification> handle(byte[] bytes) {
        PatientEvent e;
        try {
            e = PatientEvent.parseFrom(bytes == null ? new byte[0] : bytes);
        } catch (InvalidProtocolBufferException ex) {
            log.warn("Skipping a message that is not a patient event: {}", ex.getMessage());
            return Optional.empty();
        }
        if (e.getEventId().isEmpty() || e.getEmail().isBlank() || repo.existsByEventId(e.getEventId())) return Optional.empty();
        var msg = templates.forEvent(e);
        if (msg.isEmpty()) return Optional.empty();
        Notification n = new Notification(e.getEventId(), e.getPatientId(), msg.get().kind(), e.getEmail(), msg.get().subject(), msg.get().body(),
                OffsetDateTime.now(clock));
        try {
            tx.executeWithoutResult(s -> repo.saveAndFlush(n));
        } catch (DataIntegrityViolationException dup) {
            return Optional.empty(); // a concurrent redelivery got there first
        }
        deliver(n.getId());
        return repo.findById(n.getId());
    }

    public Notification deliver(UUID id) {
        Notification n = repo.findById(id).orElseThrow();
        String status;
        try {
            status = mailer.send(n);
        } catch (Exception ex) {
            log.warn("Email to patient {} failed (attempt {}): {}", n.getPatientId(), n.getAttempts() + 1, ex.getMessage());
            return tx.execute(s -> {
                Notification x = repo.findById(id).orElseThrow();
                x.failed(ex.getMessage(), maxAttempts);
                return x;
            });
        }
        return tx.execute(s -> {
            Notification x = repo.findById(id).orElseThrow();
            x.delivered(status, OffsetDateTime.now(clock));
            return x;
        });
    }

    @Scheduled(fixedDelayString = "${carenet.retry-ms:60000}", initialDelay = 15000)
    public void retryFailed() {
        for (Notification n : repo.findTop20ByStatusOrderByCreatedAtAsc("FAILED")) deliver(n.getId());
    }
}
