package app.carenet.patient;

import jakarta.persistence.*;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "billing_task")
public class BillingTask {
    @Id
    private UUID id;
    @Column(name = "patient_id", nullable = false)
    private UUID patientId;
    @Column(nullable = false)
    private String action;
    @Column(name = "holder_name", nullable = false)
    private String holderName;
    @Column(name = "holder_email", nullable = false)
    private String holderEmail;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;
    @Column(name = "done_at")
    private OffsetDateTime doneAt;
    private int attempts;
    @Column(name = "last_error")
    private String lastError;

    protected BillingTask() {}

    BillingTask(UUID patientId, String action, String name, String email, OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.patientId = patientId;
        this.action = action;
        this.holderName = name;
        this.holderEmail = email;
        this.createdAt = now;
        this.nextAttemptAt = now;
    }

    public UUID getId() { return id; }
    public UUID getPatientId() { return patientId; }
    public String getAction() { return action; }
    public String getHolderName() { return holderName; }
    public String getHolderEmail() { return holderEmail; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getNextAttemptAt() { return nextAttemptAt; }
    public OffsetDateTime getDoneAt() { return doneAt; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }

    void done(OffsetDateTime now) {
        this.doneAt = now;
        this.attempts++;
        this.lastError = null;
    }

    /** Backs off 5 s, 10 s, 20 s … up to 5 minutes between attempts. */
    void failed(String error, OffsetDateTime now) {
        this.attempts++;
        this.lastError = PatientDtos.truncate(error, 300);
        long seconds = Math.min(300, 5L << Math.min(6, attempts - 1));
        this.nextAttemptAt = now.plus(Duration.ofSeconds(seconds));
    }

    void retryNow(OffsetDateTime now) { this.nextAttemptAt = now; }
}
