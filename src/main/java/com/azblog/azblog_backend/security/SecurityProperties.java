package com.azblog.azblog_backend.security;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Validated
@ConfigurationProperties(prefix = "azblog.security")
public class SecurityProperties {

    private static final Pattern BCRYPT_PATTERN = Pattern.compile("^\\$2[aby]\\$\\d{2}\\$.{53}$");
    private static final Set<String> WEAK_PASSWORDS = Set.of(
            "admin",
            "azblog",
            "password",
            "changeme",
            "123456",
            "12345678",
            "azblog-dev-change-me"
    );

    @NotBlank
    private String adminUsername = "admin";
    @NotBlank
    private String adminPassword = "azblog-dev-change-me";
    private boolean requireStrongPassword = false;

    public String getAdminUsername() {
        return adminUsername;
    }

    public void setAdminUsername(String adminUsername) {
        this.adminUsername = adminUsername;
    }

    public String getAdminPassword() {
        return adminPassword;
    }

    public void setAdminPassword(String adminPassword) {
        this.adminPassword = adminPassword;
    }

    public boolean isRequireStrongPassword() {
        return requireStrongPassword;
    }

    public void setRequireStrongPassword(boolean requireStrongPassword) {
        this.requireStrongPassword = requireStrongPassword;
    }

    public boolean isBcryptHash(String raw) {
        return raw != null && BCRYPT_PATTERN.matcher(raw.trim()).matches();
    }

    public void validate() {
        if (adminUsername == null || adminUsername.isBlank()) {
            throw new IllegalStateException("ADMIN_USER (azblog.security.admin-username) must not be blank.");
        }
        if (adminPassword == null || adminPassword.isBlank()) {
            throw new IllegalStateException("ADMIN_PASSWORD (azblog.security.admin-password) must not be blank.");
        }
        if (requireStrongPassword) {
            String pwd = adminPassword.trim();
            if (!isBcryptHash(pwd)
                    && (pwd.length() < 12 || WEAK_PASSWORDS.contains(pwd.toLowerCase(Locale.ROOT)))) {
                throw new IllegalStateException(
                        "Production requires a strong ADMIN_PASSWORD (at least 12 characters, non-default) or a BCrypt hash.");
            }
        }
    }
}
