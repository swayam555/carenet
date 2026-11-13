package app.carenet.patient;

import app.carenet.common.ApiException;
import app.carenet.common.Caller;
import app.carenet.contracts.events.PatientEvent.EventType;
import app.carenet.patient.PatientDtos.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class Patients {
    private static final Map<String, String> SORTS = Map.of(
            "name", "name", "registeredDate", "registeredDate", "createdAt", "createdAt", "dateOfBirth", "dateOfBirth", "updatedAt", "updatedAt");
    private static final LocalDate EARLIEST_BIRTH = LocalDate.of(1900, 1, 1);

    private final PatientRepository patients;
    private final BillingTaskRepository tasks;
    private final Events events;
    private final Clock clock;
    private final ZoneId zone;

    public Patients(PatientRepository patients, BillingTaskRepository tasks, Events events, Clock clock,
                    @Value("${carenet.timezone:Asia/Kolkata}") String zone) {
        this.patients = patients;
        this.tasks = tasks;
        this.events = events;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
    }

    public LocalDate today() { return LocalDate.now(clock.withZone(zone)); }

    private OffsetDateTime now() { return OffsetDateTime.now(clock); }

    PatientView view(Patient p) { return PatientView.of(p, today()); }

    Patient find(UUID id) {
        return patients.findById(id).orElseThrow(() -> ApiException.notFound("Patient"));
    }

    private void checkDates(PatientRequest r, LocalDate registered) {
        LocalDate today = today();
        if (r.dateOfBirth().isAfter(today)) throw ApiException.invalid("dateOfBirth", "Date of birth can't be in the future");
        if (r.dateOfBirth().isBefore(EARLIEST_BIRTH)) throw ApiException.invalid("dateOfBirth", "Date of birth must be after 1900");
        if (registered != null) {
            if (registered.isAfter(today)) throw ApiException.invalid("registeredDate", "Registered date can't be in the future");
            if (registered.isBefore(r.dateOfBirth())) throw ApiException.invalid("registeredDate", "Registered date can't be before the date of birth");
        }
    }

    private void checkEmailFree(String email, UUID self) {
        patients.findByEmail(email).filter(p -> !p.getId().equals(self)).ifPresent(p -> {
            throw ApiException.conflict("email_taken", "Another patient already uses this email", "email");
        });
    }

    @Transactional(readOnly = true)
    public PageView<PatientView> list(String q, int page, int size, String sort, String dir) {
        if (page < 0) throw ApiException.invalid("page", "Page can't be negative");
        if (size < 1 || size > 100) throw ApiException.invalid("size", "Size must be between 1 and 100");
        String field = SORTS.get(sort == null ? "createdAt" : sort);
        if (field == null) throw ApiException.invalid("sort", "Sort by one of " + String.join(", ", SORTS.keySet().stream().sorted().toList()));
        Sort.Direction direction = "asc".equalsIgnoreCase(dir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        String like = q == null || q.isBlank() ? null
                : "%" + q.trim().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        Page<Patient> result = patients.search(like, PageRequest.of(page, size, Sort.by(direction, field).and(Sort.by("id"))));
        return new PageView<>(result.getContent().stream().map(this::view).toList(), page, size, result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public PatientView get(UUID id) {
        return view(find(id));
    }

    @Transactional
    public Patient create(PatientRequest r, Caller who) {
        checkDates(r, r.registeredDate());
        String email = PatientDtos.normaliseEmail(r.email());
        checkEmailFree(email, null);
        Patient p = new Patient(now(), who.email());
        p.apply(r, now(), who.email());
        patients.saveAndFlush(p);
        tasks.save(new BillingTask(p.getId(), "OPEN", p.getName(), p.getEmail(), now()));
        events.record(EventType.PATIENT_CREATED, p, who.email());
        return p;
    }

    @Transactional
    public Patient update(UUID id, PatientRequest r, Caller who) {
        Patient p = find(id);
        if (r.version() != null && r.version() != p.getVersion())
            throw ApiException.conflict("edit_conflict", "Someone else changed this patient after you opened it. Reload and try again.", null);
        checkDates(r, r.registeredDate() != null ? r.registeredDate() : p.getRegisteredDate());
        String email = PatientDtos.normaliseEmail(r.email());
        checkEmailFree(email, id);
        boolean holderChanged = !p.getName().equals(r.name().trim()) || !p.getEmail().equals(email);
        p.apply(r, now(), who.email());
        patients.saveAndFlush(p);
        if (holderChanged) tasks.save(new BillingTask(p.getId(), "OPEN", p.getName(), p.getEmail(), now())); // keeps billing's holder details in sync
        events.record(EventType.PATIENT_UPDATED, p, who.email());
        return p;
    }

    @Transactional
    public void delete(UUID id, Caller who) {
        Patient p = find(id);
        events.record(EventType.PATIENT_DELETED, p, who.email());
        tasks.findByPatientIdAndDoneAtIsNullOrderByCreatedAtAsc(id).forEach(t -> t.done(now())); // no point opening it now
        tasks.save(new BillingTask(p.getId(), "CLOSE", p.getName(), p.getEmail(), now()));
        patients.delete(p);
    }
}
