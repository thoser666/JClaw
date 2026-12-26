package biz.brumm.domain.model;

import java.time.Instant;

public record ApiKey(String id, String name, String tokenHash, Instant createdAt, String role) {

    public static final String SYSTEM_ROLE = "system";

    public ApiKey(String id, String name, String tokenHash, Instant createdAt) {
        this(id, name, tokenHash, createdAt, SYSTEM_ROLE);
    }

    public ApiKey {
        if (role == null || role.isBlank()) {
            role = SYSTEM_ROLE;
        }
    }
}
