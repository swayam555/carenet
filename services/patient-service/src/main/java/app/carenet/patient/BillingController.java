package app.carenet.patient;

import app.carenet.common.ApiException;
import app.carenet.common.Caller;
import app.carenet.contracts.billing.AccountStatement;
import app.carenet.patient.PatientDtos.*;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.UUID;

/** A patient's bill, read from and written to billing-service over gRPC. */
@RestController
@RequestMapping("/patients/{id}/billing")
@Tag(name = "Billing")
public class BillingController {
    private final Patients patients;
    private final BillingClient billing;
    private final BillingWorker worker;

    public BillingController(Patients patients, BillingClient billing, BillingWorker worker) {
        this.patients = patients;
        this.billing = billing;
        this.worker = worker;
    }

    static BigDecimal money(long minor) {
        return BigDecimal.valueOf(minor, 2);
    }

    static long minor(BigDecimal amount) {
        return amount.movePointRight(2).longValueExact();
    }

    static Statement view(AccountStatement s) {
        var a = s.getAccount();
        return new Statement(a.getAccountNumber(), a.getStatus(), a.getCurrency(), money(a.getBalanceMinor()),
                money(s.getTotalChargedMinor()), money(s.getTotalPaidMinor()), a.getCreatedAt(),
                s.getEntriesList().stream().map(e -> new LedgerLine(e.getId(), e.getKind(), e.getDescription(), money(e.getAmountMinor()),
                        e.getMethod().isEmpty() ? null : e.getMethod(), e.getReference().isEmpty() ? null : e.getReference(),
                        e.getCreatedAt(), money(e.getBalanceAfterMinor()))).toList());
    }

    /** The patient must exist here, and the account must be open on the billing side. */
    private String ready(UUID id) {
        var p = patients.get(id);
        if (!"ACTIVE".equals(p.billing().status())) {
            worker.runFor(id); // one more try before saying no
            if (!"ACTIVE".equals(patients.get(id).billing().status()))
                throw new ApiException(HttpStatus.CONFLICT, "billing_pending",
                        "The billing account is still being opened. Carenet retries automatically; try again in a moment.", null);
        }
        return id.toString();
    }

    @GetMapping
    public Statement statement(HttpServletRequest req, @PathVariable UUID id) {
        Caller.from(req);
        return view(billing.statement(ready(id)));
    }

    @PostMapping("/charges")
    public Statement charge(HttpServletRequest req, @PathVariable UUID id, @Valid @RequestBody ChargeRequest body) {
        Caller.from(req).requireWrite();
        return view(billing.charge(ready(id), body.description().trim(), minor(body.amount()), PatientDtos.blankToNull(body.idempotencyKey())));
    }

    @PostMapping("/payments")
    public Statement pay(HttpServletRequest req, @PathVariable UUID id, @Valid @RequestBody PaymentRequest body) {
        Caller.from(req).requireWrite();
        return view(billing.pay(ready(id), minor(body.amount()), body.method(), PatientDtos.blankToNull(body.reference()),
                PatientDtos.blankToNull(body.idempotencyKey())));
    }
}
