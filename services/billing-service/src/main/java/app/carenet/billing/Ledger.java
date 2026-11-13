package app.carenet.billing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Billing accounts and their ledger. Every balance change is a ledger entry; the balance never moves on its own. */
@Service
public class Ledger {
    /** ₹1 crore in paise: a sanity cap on any single charge or payment. */
    static final long MAX_AMOUNT_MINOR = 1_000_000_000L;
    static final Set<String> METHODS = Set.of("CASH", "CARD", "UPI", "INSURANCE", "BANK_TRANSFER");

    private final AccountRepository accounts;
    private final LedgerRepository entries;
    private final Clock clock;
    private final String currency;

    public Ledger(AccountRepository accounts, LedgerRepository entries, Clock clock, @Value("${carenet.currency:INR}") String currency) {
        this.accounts = accounts;
        this.entries = entries;
        this.clock = clock;
        this.currency = currency;
    }

    /** Runs the query paths once at startup so the first real call isn't slowed by class loading and JIT warm-up. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void warmUp() {
        try {
            statement(UUID.randomUUID().toString());
        } catch (BillingException expected) {
            // no such account: that's the point
        }
        entries.findByAccountIdOrderByCreatedAtDescIdDesc(UUID.randomUUID());
    }

    public record Statement(Account account, List<LedgerEntry> entries, long totalCharged, long totalPaid) {}

    static UUID patientId(String raw) {
        try {
            return UUID.fromString(raw == null ? "" : raw.trim());
        } catch (IllegalArgumentException e) {
            throw BillingException.invalid("patient_id must be a UUID");
        }
    }

    private OffsetDateTime now() { return OffsetDateTime.now(clock); }

    /** Idempotent: the second call for the same patient returns the account created by the first. */
    @Transactional
    public Account open(String rawPatientId, String name, String email) {
        UUID pid = patientId(rawPatientId);
        if (name == null || name.isBlank()) throw BillingException.invalid("name is required");
        if (email == null || email.isBlank()) throw BillingException.invalid("email is required");
        var existing = accounts.findByPatientId(pid);
        if (existing.isPresent()) {
            existing.get().updateHolder(name.trim(), email.trim());
            return existing.get();
        }
        try {
            return accounts.saveAndFlush(new Account(pid, accounts.nextAccountNumber(), name.trim(), email.trim().toLowerCase(Locale.ROOT), currency, now()));
        } catch (DataIntegrityViolationException race) {
            // a concurrent call created it first
            return accounts.findByPatientId(pid).orElseThrow(() -> race);
        }
    }

    @Transactional(readOnly = true)
    public Statement statement(String rawPatientId) {
        Account a = accounts.findByPatientId(patientId(rawPatientId))
                .orElseThrow(() -> BillingException.notFound("No billing account for patient " + rawPatientId));
        return statementOf(a);
    }

    private Statement statementOf(Account a) {
        List<LedgerEntry> list = entries.findByAccountIdOrderByCreatedAtDescIdDesc(a.getId());
        long charged = list.stream().filter(e -> e.getKind().equals("CHARGE")).mapToLong(LedgerEntry::getAmountMinor).sum();
        long paid = list.stream().filter(e -> e.getKind().equals("PAYMENT")).mapToLong(LedgerEntry::getAmountMinor).sum();
        return new Statement(a, list, charged, paid);
    }

    private static void checkAmount(long amount) {
        if (amount <= 0) throw BillingException.invalid("amount must be greater than zero");
        if (amount > MAX_AMOUNT_MINOR) throw BillingException.invalid("amount is larger than the allowed maximum");
    }

    private static String clean(String s, int max, String field) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        if (t.length() > max) throw BillingException.invalid(field + " must be at most " + max + " characters");
        return t;
    }

    private Account lockActive(String rawPatientId) {
        Account a = accounts.lockByPatientId(patientId(rawPatientId))
                .orElseThrow(() -> BillingException.notFound("No billing account for patient " + rawPatientId));
        if (!a.isActive()) throw BillingException.closed("Billing account " + a.getAccountNumber() + " is closed");
        return a;
    }

    @Transactional
    public Statement charge(String rawPatientId, String description, long amount, String idempotencyKey) {
        String desc = clean(description, 200, "description");
        if (desc == null) throw BillingException.invalid("description is required");
        checkAmount(amount);
        String key = clean(idempotencyKey, 100, "idempotency_key");
        Account a = lockActive(rawPatientId);
        if (key != null && entries.findByAccountIdAndIdempotencyKey(a.getId(), key).isPresent()) return statementOf(a);
        a.apply(amount);
        entries.save(new LedgerEntry(a.getId(), "CHARGE", desc, amount, null, null, key, a.getBalanceMinor(), now()));
        return statementOf(a);
    }

    @Transactional
    public Statement pay(String rawPatientId, long amount, String method, String reference, String idempotencyKey) {
        checkAmount(amount);
        String m = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(m)) throw BillingException.invalid("method must be one of " + String.join(", ", METHODS.stream().sorted().toList()));
        String ref = clean(reference, 100, "reference");
        String key = clean(idempotencyKey, 100, "idempotency_key");
        Account a = lockActive(rawPatientId);
        if (key != null && entries.findByAccountIdAndIdempotencyKey(a.getId(), key).isPresent()) return statementOf(a);
        a.apply(-amount);
        String desc = "Payment by " + switch (m) {
            case "UPI" -> "UPI";
            case "BANK_TRANSFER" -> "bank transfer";
            default -> m.toLowerCase(Locale.ROOT);
        };
        entries.save(new LedgerEntry(a.getId(), "PAYMENT", desc, amount, m, ref, key, a.getBalanceMinor(), now()));
        return statementOf(a);
    }

    /** Closing twice is fine; the first close time is kept. */
    @Transactional
    public Account close(String rawPatientId) {
        Account a = accounts.lockByPatientId(patientId(rawPatientId))
                .orElseThrow(() -> BillingException.notFound("No billing account for patient " + rawPatientId));
        if (a.isActive()) a.close(now());
        return a;
    }
}
