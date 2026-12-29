package biz.brumm.domain.service;

import biz.brumm.config.AuthProperties;
import biz.brumm.domain.model.ApiKey;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.port.out.ApiKeyStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int MAX_NAME_LENGTH = 100;

    private final ApiKeyStore apiKeyStore;
    private final AuditService auditService;
    private final CallerContextService callerContextService;
    private final AuthProperties authProperties;

    public AuthService(ApiKeyStore apiKeyStore) {
        this(apiKeyStore, null, null, null);
    }

    public AuthService(ApiKeyStore apiKeyStore, AuditService auditService) {
        this(apiKeyStore, auditService, null, null);
    }

    public AuthService(ApiKeyStore apiKeyStore, AuditService auditService, CallerContextService callerContextService) {
        this(apiKeyStore, auditService, callerContextService, null);
    }

    @Autowired
    public AuthService(ApiKeyStore apiKeyStore, AuditService auditService, CallerContextService callerContextService,
                       AuthProperties authProperties) {
        this.apiKeyStore = apiKeyStore;
        this.auditService = auditService;
        this.callerContextService = callerContextService;
        this.authProperties = authProperties == null ? AuthProperties.disabled() : authProperties;
    }

    public boolean isValidToken(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        String hash = hashToken(token);
        return apiKeyStore.findByTokenHash(hash).isPresent();
    }

    public Optional<ApiKey> findApiKeyByToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String hash = hashToken(token);
        return apiKeyStore.findByTokenHash(hash);
    }

    public List<ApiKey> listApiKeys() {
        return apiKeyStore.findAll();
    }

    /**
     * Erstellt einen neuen API-Key und gibt das rohe Token-Format zurück.
     * Das Token wird nur einmalig angezeigt und kann danach nicht wieder abgerufen werden.
     *
     * @param name Bezeichnung für den API-Key
     * @return Das rohe Token (Base64URL)
     */
    public String createApiKey(String name) {
        return createApiKey(name, null);
    }

    /** Erstellt einen API-Key mit einer Aufrufer-Rolle (P4-31); unbekannte Rollen werden abgelehnt. */
    public String createApiKey(String name, String role) {
        String safeName = validateName(name);
        String effectiveRole = role == null || role.isBlank()
                ? (callerContextService == null ? ApiKey.SYSTEM_ROLE : callerContextService.defaultRole())
                : role.trim();
        if (callerContextService != null && !callerContextService.isKnownRole(effectiveRole)) {
            throw new IllegalArgumentException("Unbekannte Aufrufer-Rolle: " + effectiveRole);
        }
        List<ApiKey> existing = apiKeyStore.findAll();
        if (existing != null && existing.size() >= authProperties.maxTokens()) {
            throw new IllegalArgumentException(
                    "Maximale Anzahl von API-Tokens (" + authProperties.maxTokens() + ") erreicht.");
        }
        String rawToken = generateToken();
        String hash = hashToken(rawToken);
        ApiKey apiKey = new ApiKey(UUID.randomUUID().toString(), safeName, hash, Instant.now(), effectiveRole);
        apiKeyStore.save(apiKey);
        log.info("API-Key '{}' erstellt.", safeName);
        if (auditService != null) {
            auditService.write(AuditEventTypes.AUTH_TOKEN_CREATED, AuditOutcome.ALLOWED,
                    AuditService.SYSTEM_ACTOR, null, "token:" + apiKey.id(),
                    java.util.Map.of("tokenId", apiKey.id(), "tokenName", safeName));
        }
        return rawToken;
    }

    public boolean deleteApiKey(String id) {
        apiKeyStore.deleteById(id);
        if (auditService != null) {
            auditService.write(AuditEventTypes.AUTH_TOKEN_DELETED, AuditOutcome.ALLOWED,
                    AuditService.SYSTEM_ACTOR, null, "token:" + id,
                    java.util.Map.of("tokenId", id == null ? "" : id));
        }
        return true;
    }

    private static String validateName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Name ist erforderlich.");
        }
        String trimmed = name.strip();
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Name ist zu lang (maximal " + MAX_NAME_LENGTH + " Zeichen).");
        }
        if (trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Name enthaelt ungueltige Zeichen.");
        }
        return trimmed;
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 nicht verfügbar", e);
        }
    }
}
