package app.carenet.patient;

import app.carenet.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Carries out billing tasks: open an account when a patient is registered (or renamed), close it when the patient
 * is removed. Runs straight away for the request that created the task, then retries with backoff if billing was down.
 * Both calls are idempotent on the billing side, so running a task twice is harmless.
 */
@Component
public class BillingWorker {
    private static final Logger log = LoggerFactory.getLogger(BillingWorker.class);
    private final BillingTaskRepository tasks;
    private final PatientRepository patients;
    private final BillingClient billing;
    private final TransactionTemplate tx;
    private final Clock clock;

    public BillingWorker(BillingTaskRepository tasks, PatientRepository patients, BillingClient billing, TransactionTemplate tx, Clock clock) {
        this.tasks = tasks;
        this.patients = patients;
        this.billing = billing;
        this.tx = tx;
        this.clock = clock;
    }

    private OffsetDateTime now() { return OffsetDateTime.now(clock); }

    public void runFor(UUID patientId) {
        tasks.findByPatientIdAndDoneAtIsNullOrderByCreatedAtAsc(patientId).forEach(this::run);
    }

    @Scheduled(fixedDelayString = "${carenet.billing.retry-ms:10000}", initialDelay = 3000)
    public void retryDue() {
        List<BillingTask> due = tasks.findTop50ByDoneAtIsNullAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(now());
        for (BillingTask t : due) {
            if (!run(t)) break; // billing is still down; wait for the next round
        }
    }

    /** @return false if billing could not be reached. */
    boolean run(BillingTask t) {
        String pid = t.getPatientId().toString();
        try {
            if (t.getAction().equals("OPEN")) {
                var account = billing.open(pid, t.getHolderName(), t.getHolderEmail());
                tx.executeWithoutResult(s -> {
                    patients.findById(t.getPatientId()).ifPresent(p -> p.billingOpened(account.getAccountNumber()));
                    tasks.findById(t.getId()).ifPresent(x -> x.done(now()));
                });
            } else {
                try {
                    billing.close(pid);
                } catch (ApiException e) {
                    if (!e.code().equals("billing_account_not_found")) throw e; // never opened: nothing to close
                }
                tx.executeWithoutResult(s -> tasks.findById(t.getId()).ifPresent(x -> x.done(now())));
            }
            return true;
        } catch (ApiException e) {
            tx.executeWithoutResult(s -> tasks.findById(t.getId()).ifPresent(x -> x.failed(e.getMessage(), now())));
            log.warn("Billing {} for patient {} failed (attempt {}): {}", t.getAction(), pid, t.getAttempts() + 1, e.getMessage());
            return !e.code().equals("billing_unavailable");
        }
    }

    /** Makes every waiting task due now and runs them. */
    public int retryAllNow() {
        tx.executeWithoutResult(s -> tasks.findTop20ByDoneAtIsNullOrderByCreatedAtAsc().forEach(t -> t.retryNow(now())));
        int before = (int) tasks.countByDoneAtIsNull();
        retryDue();
        return before - (int) tasks.countByDoneAtIsNull();
    }
}
