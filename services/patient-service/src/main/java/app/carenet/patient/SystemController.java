package app.carenet.patient;

import app.carenet.common.Caller;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** How far behind the background work is: events not yet in Kafka and billing calls not yet made. */
@RestController
@RequestMapping("/patients/system")
public class SystemController {
    private final OutboxRepository outbox;
    private final BillingTaskRepository tasks;
    private final PatientRepository patients;
    private final OutboxPublisher publisher;
    private final BillingWorker worker;

    public SystemController(OutboxRepository outbox, BillingTaskRepository tasks, PatientRepository patients, OutboxPublisher publisher, BillingWorker worker) {
        this.outbox = outbox;
        this.tasks = tasks;
        this.patients = patients;
        this.publisher = publisher;
        this.worker = worker;
    }

    record TaskView(String patientId, String action, int attempts, String lastError, OffsetDateTime nextAttemptAt, OffsetDateTime createdAt) {}

    @GetMapping("/backlog")
    public Map<String, Object> backlog(HttpServletRequest req) {
        Caller.from(req);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("patients", patients.count());
        m.put("billingPending", patients.countByBillingStatus("PENDING"));
        m.put("eventsWaiting", outbox.countByPublishedAtIsNull());
        m.put("oldestWaitingEvent", outbox.oldestPending());
        m.put("billingTasksWaiting", tasks.countByDoneAtIsNull());
        List<TaskView> list = tasks.findTop20ByDoneAtIsNullOrderByCreatedAtAsc().stream()
                .map(t -> new TaskView(t.getPatientId().toString(), t.getAction(), t.getAttempts(), t.getLastError(), t.getNextAttemptAt(), t.getCreatedAt())).toList();
        m.put("billingTasks", list);
        return m;
    }

    @PostMapping("/retry")
    public Map<String, Object> retry(HttpServletRequest req) {
        Caller.from(req).requireWrite();
        int billingDone = worker.retryAllNow();
        int published = publisher.flush();
        return Map.of("billingTasksCompleted", billingDone, "eventsPublished", published);
    }
}
