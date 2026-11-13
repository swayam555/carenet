package app.carenet.notification;

import app.carenet.common.ApiException;
import app.carenet.common.Caller;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.*;

@RestController
@RequestMapping("/notifications")
public class NotificationController {
    private static final Set<String> STATUSES = Set.of("QUEUED", "SENT", "LOGGED", "FAILED", "GAVE_UP");
    private final NotificationRepository repo;
    private final Notifier notifier;
    private final Mailer mailer;

    public NotificationController(NotificationRepository repo, Notifier notifier, Mailer mailer) {
        this.repo = repo;
        this.notifier = notifier;
        this.mailer = mailer;
    }

    record View(String id, String patientId, String kind, String recipient, String subject, String body, String status, int attempts,
                String lastError, OffsetDateTime createdAt, OffsetDateTime sentAt) {
        static View of(Notification n) {
            return new View(n.getId().toString(), n.getPatientId(), n.getKind(), n.getRecipient(), n.getSubject(), n.getBody(), n.getStatus(),
                    n.getAttempts(), n.getLastError(), n.getCreatedAt(), n.getSentAt());
        }
    }

    @GetMapping
    public Map<String, Object> list(HttpServletRequest req, @RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                    @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        Caller.from(req);
        if (status != null && !status.isBlank() && !STATUSES.contains(status)) throw ApiException.invalid("status", "Unknown status " + status);
        if (page < 0) throw ApiException.invalid("page", "Page can't be negative");
        if (size < 1 || size > 100) throw ApiException.invalid("size", "Size must be between 1 and 100");
        String like = q == null || q.isBlank() ? null
                : "%" + q.trim().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        var result = repo.search(status == null || status.isBlank() ? null : status, like,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", result.getContent().stream().map(View::of).toList());
        out.put("page", page);
        out.put("size", size);
        out.put("total", result.getTotalElements());
        out.put("totalPages", result.getTotalPages());
        return out;
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(HttpServletRequest req) {
        Caller.from(req);
        Map<String, Long> by = new TreeMap<>();
        STATUSES.forEach(s -> by.put(s, 0L));
        for (Object[] r : repo.countByStatus()) by.put((String) r[0], ((Number) r[1]).longValue());
        return Map.of("byStatus", by, "smtpConfigured", mailer.enabled());
    }

    @PostMapping("/{id}/resend")
    public View resend(HttpServletRequest req, @PathVariable UUID id) {
        Caller.from(req).requireWrite();
        repo.findById(id).orElseThrow(() -> ApiException.notFound("Notification"));
        return View.of(notifier.deliver(id));
    }
}
