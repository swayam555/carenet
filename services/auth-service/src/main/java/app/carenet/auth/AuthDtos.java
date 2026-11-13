package app.carenet.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.OffsetDateTime;

public final class AuthDtos {
    private AuthDtos() {}

    public record LoginRequest(@NotBlank(message = "Email is required") String email,
                               @NotBlank(message = "Password is required") String password) {}

    public record RegisterRequest(@NotBlank(message = "Name is required") @Size(max = 100, message = "Name can be at most 100 characters") String name,
                                  @NotBlank(message = "Email is required") @Email(message = "Enter a valid email address") @Size(max = 254) String email,
                                  @NotBlank(message = "Password is required") String password) {}

    public record CreateUserRequest(@NotBlank(message = "Name is required") @Size(max = 100, message = "Name can be at most 100 characters") String name,
                                    @NotBlank(message = "Email is required") @Email(message = "Enter a valid email address") @Size(max = 254) String email,
                                    @NotBlank(message = "Password is required") String password,
                                    @NotBlank(message = "Role is required") @Pattern(regexp = "ADMIN|STAFF|VIEWER", message = "Role must be ADMIN, STAFF or VIEWER") String role) {}

    public record UpdateUserRequest(@Size(min = 1, max = 100, message = "Name must be 1 to 100 characters") String name,
                                    @Pattern(regexp = "ADMIN|STAFF|VIEWER", message = "Role must be ADMIN, STAFF or VIEWER") String role,
                                    Boolean active,
                                    String password) {}

    public record PasswordChange(@NotBlank(message = "Current password is required") String currentPassword,
                                 @NotBlank(message = "New password is required") String newPassword) {}

    public record UserView(String id, String email, String name, String role, boolean active, OffsetDateTime createdAt, OffsetDateTime lastLoginAt) {
        static UserView of(User u) {
            return new UserView(u.getId().toString(), u.getEmail(), u.getName(), u.getRole(), u.isActive(), u.getCreatedAt(), u.getLastLoginAt());
        }
    }

    public record TokenResponse(String token, String tokenType, Instant expiresAt, UserView user) {}

    /** What the gateway gets back from /auth/validate. */
    public record Identity(String userId, String email, String name, String role, Instant expiresAt) {}
}
