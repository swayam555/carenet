package app.carenet.patient;

import app.carenet.common.Caller;
import app.carenet.patient.PatientDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.groups.Default;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/patients")
@Tag(name = "Patients")
public class PatientController {
    private final Patients patients;
    private final BillingWorker billing;
    private final OutboxPublisher outbox;

    public PatientController(Patients patients, BillingWorker billing, OutboxPublisher outbox) {
        this.patients = patients;
        this.billing = billing;
        this.outbox = outbox;
    }

    @GetMapping
    @Operation(summary = "List patients", description = "Search by name, email, phone or billing account number. Paged.")
    public PageView<PatientView> list(HttpServletRequest req, @RequestParam(required = false) String q,
                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
                                      @RequestParam(defaultValue = "createdAt") String sort, @RequestParam(defaultValue = "desc") String dir) {
        Caller.from(req);
        return patients.list(q, page, size, sort, dir);
    }

    @GetMapping("/{id}")
    public PatientView get(HttpServletRequest req, @PathVariable UUID id) {
        Caller.from(req);
        return patients.get(id);
    }

    @PostMapping
    @Operation(summary = "Register a patient", description = "Also opens a billing account (gRPC) and publishes PATIENT_CREATED.")
    public ResponseEntity<PatientView> create(HttpServletRequest req, @Validated({Default.class, PatientDtos.OnCreate.class}) @RequestBody PatientRequest body) {
        Caller who = Caller.from(req).requireWrite();
        Patient p = patients.create(body, who);
        billing.runFor(p.getId());
        outbox.kick();
        return ResponseEntity.created(URI.create("/api/patients/" + p.getId())).body(patients.get(p.getId()));
    }

    @PutMapping("/{id}")
    public PatientView update(HttpServletRequest req, @PathVariable UUID id, @Validated @RequestBody PatientRequest body) {
        Caller who = Caller.from(req).requireWrite();
        patients.update(id, body, who);
        billing.runFor(id);
        outbox.kick();
        return patients.get(id);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Remove a patient", description = "Administrators only. The billing account is closed but its history is kept.")
    public ResponseEntity<Void> delete(HttpServletRequest req, @PathVariable UUID id) {
        Caller who = Caller.from(req).requireAdmin();
        patients.delete(id, who);
        billing.runFor(id);
        outbox.kick();
        return ResponseEntity.noContent().build();
    }
}
