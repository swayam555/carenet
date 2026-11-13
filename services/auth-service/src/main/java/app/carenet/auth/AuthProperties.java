package app.carenet.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("carenet")
public record AuthProperties(String jwtSecret, int tokenMinutes, int bcryptCost, boolean openSignup,
                             int loginAttempts, int loginWindowSeconds, String adminEmail, String adminPassword, boolean demoUsers) {}
