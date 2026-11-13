package app.carenet.patient;

import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import java.util.List;
import java.util.Locale;

public final class PatientDtos {
    private PatientDtos() {}

    /** Bean Validation group for rules that only apply when a patient is first registered. */
    public interface OnCreate {}

    public record PatientRequest(
            @NotBlank(message = "Name is required") @Size(max = 100, message = "Name can be at most 100 characters") String name,
            @NotBlank(message = "Email is required") @Email(message = "Enter a valid email address") @Size(max = 254, message = "Email is too long") String email,
            @Pattern(regexp = "^$|^[+]?[0-9 ()-]{7,20}$", message = "Enter a phone number like +91 98765 43210") String phone,
            @Pattern(regexp = "^$|FEMALE|MALE|OTHER|UNDISCLOSED", message = "Gender must be FEMALE, MALE, OTHER or UNDISCLOSED") String gender,
            @NotNull(message = "Date of birth is required") LocalDate dateOfBirth,
            @NotBlank(message = "Address is required") @Size(max = 255, message = "Address can be at most 255 characters") String address,
            @NotNull(groups = OnCreate.class, message = "Registered date is required") LocalDate registeredDate,
            @Size(max = 1000, message = "Notes can be at most 1000 characters") String notes,
            Long version) {}

    public record Billing(String status, String accountNumber) {}

    public record PatientView(String id, String name, String email, String phone, String gender, LocalDate dateOfBirth, Integer age,
                              String address, LocalDate registeredDate, String notes, Billing billing,
                              OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy, long version) {
        static PatientView of(Patient p, LocalDate today) {
            Integer age = p.getDateOfBirth() == null ? null : Period.between(p.getDateOfBirth(), today).getYears();
            return new PatientView(p.getId().toString(), p.getName(), p.getEmail(), p.getPhone(), p.getGender(), p.getDateOfBirth(), age,
                    p.getAddress(), p.getRegisteredDate(), p.getNotes(), new Billing(p.getBillingStatus(), p.getBillingAccountNumber()),
                    p.getCreatedAt(), p.getUpdatedAt(), p.getCreatedBy(), p.getUpdatedBy(), p.getVersion());
        }
    }

    public record PageView<T>(List<T> items, int page, int size, long total, int totalPages) {}

    public record ChargeRequest(@NotBlank(message = "Description is required") @Size(max = 200, message = "Description can be at most 200 characters") String description,
                                @NotNull(message = "Amount is required") @DecimalMin(value = "0.01", message = "Amount must be at least 0.01")
                                @Digits(integer = 7, fraction = 2, message = "Amount can have at most 2 decimals and 7 digits before the point") java.math.BigDecimal amount,
                                @Size(max = 100) String idempotencyKey) {}

    public record PaymentRequest(@NotNull(message = "Amount is required") @DecimalMin(value = "0.01", message = "Amount must be at least 0.01")
                                 @Digits(integer = 7, fraction = 2, message = "Amount can have at most 2 decimals and 7 digits before the point") java.math.BigDecimal amount,
                                 @NotBlank(message = "Payment method is required")
                                 @Pattern(regexp = "CASH|CARD|UPI|INSURANCE|BANK_TRANSFER", message = "Method must be CASH, CARD, UPI, INSURANCE or BANK_TRANSFER") String method,
                                 @Size(max = 100, message = "Reference can be at most 100 characters") String reference,
                                 @Size(max = 100) String idempotencyKey) {}

    public record LedgerLine(String id, String kind, String description, java.math.BigDecimal amount, String method, String reference,
                             String createdAt, java.math.BigDecimal balanceAfter) {}

    public record Statement(String accountNumber, String status, String currency, java.math.BigDecimal balance,
                            java.math.BigDecimal totalCharged, java.math.BigDecimal totalPaid, String openedAt, List<LedgerLine> entries) {}

    static String normaliseEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
