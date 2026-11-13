package app.carenet.billing;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "ledger_entry")
public class LedgerEntry {
    @Id
    private UUID id;
    @Column(name = "account_id", nullable = false)
    private UUID accountId;
    @Column(nullable = false)
    private String kind;
    @Column(nullable = false)
    private String description;
    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;
    private String method;
    private String reference;
    @Column(name = "idempotency_key")
    private String idempotencyKey;
    @Column(name = "balance_after_minor", nullable = false)
    private long balanceAfterMinor;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected LedgerEntry() {}

    LedgerEntry(UUID accountId, String kind, String description, long amountMinor, String method, String reference,
                String idempotencyKey, long balanceAfterMinor, OffsetDateTime createdAt) {
        this.id = UUID.randomUUID();
        this.accountId = accountId;
        this.kind = kind;
        this.description = description;
        this.amountMinor = amountMinor;
        this.method = method;
        this.reference = reference;
        this.idempotencyKey = idempotencyKey;
        this.balanceAfterMinor = balanceAfterMinor;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getAccountId() { return accountId; }
    public String getKind() { return kind; }
    public String getDescription() { return description; }
    public long getAmountMinor() { return amountMinor; }
    public String getMethod() { return method; }
    public String getReference() { return reference; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public long getBalanceAfterMinor() { return balanceAfterMinor; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
