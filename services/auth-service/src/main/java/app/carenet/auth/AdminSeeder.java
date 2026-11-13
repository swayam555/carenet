package app.carenet.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * On an empty database, creates the first administrator from CARENET_ADMIN_EMAIL / CARENET_ADMIN_PASSWORD.
 * Without a password a random one is generated and logged once. With CARENET_DEMO_USERS=true it also adds
 * a staff and a viewer account (password "carenet-demo") for trying the roles out.
 */
@Component
public class AdminSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);
    static final String DEMO_PASSWORD = "carenet-demo";
    private final UserRepository users;
    private final Accounts accounts;
    private final AuthProperties props;

    public AdminSeeder(UserRepository users, Accounts accounts, AuthProperties props) {
        this.users = users;
        this.accounts = accounts;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.count() > 0) return;
        String password = props.adminPassword();
        if (password == null || password.isBlank()) {
            byte[] b = new byte[9];
            new SecureRandom().nextBytes(b);
            password = HexFormat.of().formatHex(b);
            log.warn("CARENET_ADMIN_PASSWORD is not set. First administrator: {} / {}  (change it after logging in)", props.adminEmail(), password);
        }
        accounts.create("Administrator", props.adminEmail(), password, "ADMIN");
        log.info("Created the first administrator {}", props.adminEmail());
        if (props.demoUsers()) {
            accounts.create("Dr. Neha Kapoor", "staff@carenet.local", DEMO_PASSWORD, "STAFF");
            accounts.create("Front Desk (view only)", "viewer@carenet.local", DEMO_PASSWORD, "VIEWER");
            log.info("Demo users: staff@carenet.local and viewer@carenet.local, password {}", DEMO_PASSWORD);
        }
    }
}
