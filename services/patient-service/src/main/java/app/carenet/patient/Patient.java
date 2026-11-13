package app.carenet.patient;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "patient")
public class Patient {
    @Id
    private UUID id;
    @Column(nullable = false)
    private String name;
    @Column(nullable = false, unique = true)
    private String email;
    private String phone;
    private String gender;
    @Column(name = "date_of_birth", nullable = false)
    private LocalDate dateOfBirth;
    @Column(nullable = false)
    private String address;
    @Column(name = "registered_date", nullable = false)
    private LocalDate registeredDate;
    private String notes;
    @Column(name = "billing_status", nullable = false)
    private String billingStatus;
    @Column(name = "billing_account_number")
    private String billingAccountNumber;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "updated_by")
    private String updatedBy;
    @Version
    private long version;

    protected Patient() {}

    Patient(OffsetDateTime now, String actor) {
        this.id = UUID.randomUUID();
        this.billingStatus = "PENDING";
        this.createdAt = now;
        this.updatedAt = now;
        this.createdBy = actor;
        this.updatedBy = actor;
    }

    void apply(PatientDtos.PatientRequest r, OffsetDateTime now, String actor) {
        this.name = r.name().trim();
        this.email = PatientDtos.normaliseEmail(r.email());
        this.phone = PatientDtos.blankToNull(r.phone());
        this.gender = PatientDtos.blankToNull(r.gender());
        this.dateOfBirth = r.dateOfBirth();
        this.address = r.address().trim();
        if (r.registeredDate() != null) this.registeredDate = r.registeredDate();
        this.notes = PatientDtos.blankToNull(r.notes());
        this.updatedAt = now;
        this.updatedBy = actor;
    }

    void billingOpened(String accountNumber) {
        this.billingStatus = "ACTIVE";
        this.billingAccountNumber = accountNumber;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getGender() { return gender; }
    public LocalDate getDateOfBirth() { return dateOfBirth; }
    public String getAddress() { return address; }
    public LocalDate getRegisteredDate() { return registeredDate; }
    public String getNotes() { return notes; }
    public String getBillingStatus() { return billingStatus; }
    public String getBillingAccountNumber() { return billingAccountNumber; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public String getCreatedBy() { return createdBy; }
    public String getUpdatedBy() { return updatedBy; }
    public long getVersion() { return version; }
}
