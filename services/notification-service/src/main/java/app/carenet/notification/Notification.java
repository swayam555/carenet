package app.carenet.notification;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "notification")
public class Notification {
    @Id
    private UUID id;
    @Column(name = "event_id", nullable = false, unique = true)
    private String eventId;
    @Column(name = "patient_id", nullable = false)
    private String patientId;
    @Column(nullable = false)
    private String kind;
    @Column(nullable = false)
    private String recipient;
    @Column(nullable = false)
    private String subject;
    @Column(nullable = false)
    private String body;
    /** SENT (delivered to SMTP), LOGGED (no SMTP configured), FAILED (will retry), GAVE_UP. */
    @Column(nullable = false)
    private String status;
    private int attempts;
    @Column(name = "last_error")
    private String lastError;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "sent_at")
    private OffsetDateTime sentAt;

    protected Notification() {}

    Notification(String eventId, String patientId, String kind, String recipient, String subject, String body, OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.eventId = eventId;
        this.patientId = patientId;
        this.kind = kind;
        this.recipient = recipient;
        this.subject = subject;
        this.body = body;
        this.status = "QUEUED";
        this.createdAt = now;
    }

    public UUID getId() { return id; }
    public String getEventId() { return eventId; }
    public String getPatientId() { return patientId; }
    public String getKind() { return kind; }
    public String getRecipient() { return recipient; }
    public String getSubject() { return subject; }
    public String getBody() { return body; }
    public String getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getSentAt() { return sentAt; }

    void delivered(String status, OffsetDateTime now) {
        this.status = status;
        this.attempts++;
        this.sentAt = now;
        this.lastError = null;
    }

    void failed(String error, int maxAttempts) {
        this.attempts++;
        this.lastError = error == null ? "unknown error" : error.substring(0, Math.min(300, error.length()));
        this.status = attempts >= maxAttempts ? "GAVE_UP" : "FAILED";
    }
}
