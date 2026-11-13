package app.carenet.patient;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface PatientRepository extends JpaRepository<Patient, UUID> {
    Optional<Patient> findByEmail(String email);

    @Query("""
            select p from Patient p
            where :q is null
               or lower(p.name) like :q escape '!'
               or lower(p.email) like :q escape '!'
               or lower(coalesce(p.phone, '')) like :q escape '!'
               or lower(coalesce(p.billingAccountNumber, '')) like :q escape '!'
            """)
    Page<Patient> search(String q, Pageable pageable);

    long countByBillingStatus(String status);
}

interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {
    List<OutboxEvent> findTop100ByPublishedAtIsNullOrderByCreatedAtAsc();

    long countByPublishedAtIsNull();

    @Query("select min(e.createdAt) from OutboxEvent e where e.publishedAt is null")
    OffsetDateTime oldestPending();
}

interface BillingTaskRepository extends JpaRepository<BillingTask, UUID> {
    List<BillingTask> findTop50ByDoneAtIsNullAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(OffsetDateTime now);

    List<BillingTask> findByPatientIdAndDoneAtIsNullOrderByCreatedAtAsc(UUID patientId);

    List<BillingTask> findTop20ByDoneAtIsNullOrderByCreatedAtAsc();

    long countByDoneAtIsNull();
}
