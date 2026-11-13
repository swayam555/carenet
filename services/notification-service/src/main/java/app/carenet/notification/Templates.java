package app.carenet.notification;

import app.carenet.contracts.events.PatientEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** The emails a patient can get. Plain text, short, and with nothing a patient didn't already give us. */
@Component
public class Templates {
    private final String clinic;
    private final boolean notifyUpdates;

    public Templates(@Value("${carenet.clinic-name}") String clinic, @Value("${carenet.notify-updates:true}") boolean notifyUpdates) {
        this.clinic = clinic;
        this.notifyUpdates = notifyUpdates;
    }

    public record Message(String kind, String subject, String body) {}

    static String firstName(String name) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) return "there";
        String first = n.split("\\s+")[0];
        return first.matches("(?i)(dr|mr|mrs|ms|mx)\\.?") && n.split("\\s+").length > 1 ? n : first;
    }

    public Optional<Message> forEvent(PatientEvent e) {
        String hi = "Hello " + firstName(e.getName()) + ",\n\n";
        String sign = "\n\nWarm regards,\n" + clinic + "\n\nThis is an automated message. Please don't reply to it.";
        return switch (e.getType()) {
            case PATIENT_CREATED -> Optional.of(new Message("WELCOME", "Welcome to " + clinic,
                    hi + "You're now registered with " + clinic + ". Your billing account has been opened, so charges and payments "
                            + "from your visits will appear on one statement.\n\nIf any of your details are wrong, let the front desk know at your next visit." + sign));
            case PATIENT_UPDATED -> notifyUpdates ? Optional.of(new Message("DETAILS_UPDATED", "Your details at " + clinic + " were updated",
                    hi + "Your contact or personal details were just updated in our records. If you didn't ask for this change, "
                            + "please contact the clinic." + sign)) : Optional.empty();
            case PATIENT_DELETED -> Optional.of(new Message("RECORDS_CLOSED", "Your record at " + clinic + " has been closed",
                    hi + "Your patient record has been closed. Your billing history is kept as required for accounting; "
                            + "contact the clinic if you have questions about an outstanding balance." + sign));
            default -> Optional.empty();
        };
    }
}
