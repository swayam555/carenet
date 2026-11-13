package app.carenet.patient;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "outbox_event")
public class OutboxEvent {
    @Id
    private UUID id;
    @Column(name = "event_key", nullable = false)
    private String key;
    @Column(name = "event_type", nullable = false)
    private String type;
    @Column(nullable = false)
    private byte[] payload;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "published_at")
    private OffsetDateTime publishedAt;
    private int attempts;
    @Column(name = "last_error")
    private String lastError;

    protected OutboxEvent() {}

    OutboxEvent(UUID id, String key, String type, byte[] payload, OffsetDateTime now) {
        this.id = id;
        this.key = key;
        this.type = type;
        this.payload = payload;
        this.createdAt = now;
    }

    public UUID getId() { return id; }
    public String getKey() { return key; }
    public String getType() { return type; }
    public byte[] getPayload() { return payload; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getPublishedAt() { return publishedAt; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }

    void published(OffsetDateTime now) {
        this.publishedAt = now;
        this.attempts++;
        this.lastError = null;
    }

    void failed(String error) {
        this.attempts++;
        this.lastError = PatientDtos.truncate(error, 300);
    }
}
