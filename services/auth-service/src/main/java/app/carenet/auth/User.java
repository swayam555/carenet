package app.carenet.auth;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "app_user")
public class User {
    @Id
    private UUID id;
    @Column(nullable = false, unique = true)
    private String email;
    @Column(nullable = false)
    private String name;
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;
    @Column(nullable = false)
    private String role;
    @Column(nullable = false)
    private boolean active = true;
    /** Bumped on password change, role change or deactivation: older tokens stop validating. */
    @Column(name = "token_version", nullable = false)
    private int tokenVersion;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "last_login_at")
    private OffsetDateTime lastLoginAt;

    protected User() {}

    public User(String email, String name, String passwordHash, String role, OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.name = name;
        this.passwordHash = passwordHash;
        this.role = role;
        this.createdAt = now;
    }

    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getName() { return name; }
    public String getPasswordHash() { return passwordHash; }
    public String getRole() { return role; }
    public boolean isActive() { return active; }
    public int getTokenVersion() { return tokenVersion; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getLastLoginAt() { return lastLoginAt; }

    void setName(String name) { this.name = name; }
    void loggedIn(OffsetDateTime now) { this.lastLoginAt = now; }

    void changePassword(String hash) {
        this.passwordHash = hash;
        this.tokenVersion++;
    }

    void changeRole(String role) {
        if (!role.equals(this.role)) {
            this.role = role;
            this.tokenVersion++;
        }
    }

    void setActive(boolean active) {
        if (active != this.active) {
            this.active = active;
            this.tokenVersion++;
        }
    }
}
