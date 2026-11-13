package app.carenet.notification;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** Sends through SMTP when it is configured; otherwise says so, and the message is only recorded ("LOGGED"). */
@Component
public class Mailer {
    private final ObjectProvider<JavaMailSender> sender;
    private final String from;
    private final boolean configured;

    // spring.mail.host is always defined (possibly empty) in application.yml, so "configured" means non-blank
    public Mailer(ObjectProvider<JavaMailSender> sender, @Value("${carenet.mail-from}") String from, @Value("${spring.mail.host:}") String host) {
        this.sender = sender;
        this.from = from;
        this.configured = host != null && !host.isBlank();
    }

    public boolean enabled() {
        return configured && sender.getIfAvailable() != null;
    }

    /** @return "SENT" or "LOGGED". Throws if SMTP refused the message. */
    public String send(Notification n) {
        if (!enabled()) return "LOGGED";
        JavaMailSender s = sender.getObject();
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(from);
        m.setTo(n.getRecipient());
        m.setSubject(n.getSubject());
        m.setText(n.getBody());
        s.send(m);
        return "SENT";
    }
}
