package app.carenet.billing;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "billing_account")
public class Account {
    @Id
    private UUID id;
    @Column(name = "patient_id", nullable = false, unique = true)
    private UUID patientId;
    @Column(name = "account_number", nullable = false)
    private long accountNumber;
    @Column(name = "holder_name", nullable = false)
    private String holderName;
    @Column(name = "holder_email", nullable = false)
    private String holderEmail;
    @Column(nullable = false)
    private String status;
    @Column(nullable = false)
    private String currency;
    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "closed_at")
    private OffsetDateTime closedAt;
    @Version
    private long version;

    protected Account() {}

    public Account(UUID patientId, long accountNumber, String name, String email, String currency, OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.patientId = patientId;
        this.accountNumber = accountNumber;
        this.holderName = name;
        this.holderEmail = email;
        this.status = "ACTIVE";
        this.currency = currency;
        this.createdAt = now;
    }

    public UUID getId() { return id; }
    public UUID getPatientId() { return patientId; }
    public long getAccountNumber() { return accountNumber; }
    public String getHolderName() { return holderName; }
    public String getHolderEmail() { return holderEmail; }
    public String getStatus() { return status; }
    public String getCurrency() { return currency; }
    public long getBalanceMinor() { return balanceMinor; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getClosedAt() { return closedAt; }

    public boolean isActive() { return "ACTIVE".equals(status); }

    void apply(long delta) { this.balanceMinor = Math.addExact(balanceMinor, delta); }

    void updateHolder(String name, String email) {
        if (name != null && !name.isBlank()) this.holderName = name;
        if (email != null && !email.isBlank()) this.holderEmail = email;
    }

    void close(OffsetDateTime now) {
        this.status = "CLOSED";
        this.closedAt = now;
    }
}
