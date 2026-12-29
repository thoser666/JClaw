package biz.brumm.domain.service;

import biz.brumm.config.AuthProperties;
import biz.brumm.config.CallerProperties;
import biz.brumm.domain.model.ApiKey;
import biz.brumm.domain.port.out.ApiKeyStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AuthServiceTest {

    private ApiKeyStore apiKeyStore;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        apiKeyStore = mock(ApiKeyStore.class);
        authService = new AuthService(apiKeyStore);
    }

    @Test
    void isValidTokenReturnsTrueForValidToken() {
        String rawToken = "test-token-123";
        String hash = authService.hashToken(rawToken);
        when(apiKeyStore.findByTokenHash(hash)).thenReturn(
                Optional.of(new ApiKey("id-1", "test", hash, java.time.Instant.now())));

        assertThat(authService.isValidToken(rawToken)).isTrue();
    }

    @Test
    void isValidTokenReturnsFalseForInvalidToken() {
        when(apiKeyStore.findByTokenHash(any())).thenReturn(Optional.empty());

        assertThat(authService.isValidToken("nonexistent-token")).isFalse();
    }

    @Test
    void isValidTokenReturnsFalseForNullToken() {
        assertThat(authService.isValidToken(null)).isFalse();
    }

    @Test
    void isValidTokenReturnsFalseForBlankToken() {
        assertThat(authService.isValidToken("   ")).isFalse();
    }

    @Test
    void createApiKeyReturnsRawToken() {
        when(apiKeyStore.save(any())).thenReturn(null);

        String rawToken = authService.createApiKey("my-key");

        assertThat(rawToken).isNotEmpty();
        verify(apiKeyStore).save(argThat(key ->
                key.name().equals("my-key") && key.tokenHash() != null));
    }

    @Test
    void createApiKeyWithConfiguredRoleStoresRole() {
        CallerContextService callerContextService = new CallerContextService(new CallerProperties("system",
                Map.of("restricted", new CallerProperties.Role(List.of("readFile"), false, false, List.of("ch-1")))));
        AuthService service = new AuthService(apiKeyStore, null, callerContextService);
        when(apiKeyStore.save(any())).thenReturn(null);

        service.createApiKey("bot", "restricted");

        verify(apiKeyStore).save(argThat(key -> "restricted".equals(key.role())));
    }

    @Test
    void createApiKeyRejectsUnknownRole() {
        CallerContextService callerContextService = new CallerContextService(new CallerProperties("system", Map.of()));
        AuthService service = new AuthService(apiKeyStore, null, callerContextService);

        assertThatThrownBy(() -> service.createApiKey("bot", "gibt-es-nicht"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Aufrufer-Rolle");
        verify(apiKeyStore, never()).save(any());
    }

    @Test
    void createApiKeyRejectsBlankName() {
        assertThatThrownBy(() -> authService.createApiKey("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Name");
        verify(apiKeyStore, never()).save(any());
    }

    @Test
    void createApiKeyRejectsTooManyActiveTokens() {
        AuthProperties properties = new AuthProperties(true, java.util.Set.of(), null, 2);
        AuthService limited = new AuthService(apiKeyStore, null, null, properties);
        when(apiKeyStore.findAll()).thenReturn(List.of(
                new ApiKey("id-1", "a", "h1", java.time.Instant.now()),
                new ApiKey("id-2", "b", "h2", java.time.Instant.now())));

        assertThatThrownBy(() -> limited.createApiKey("third"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Maximale Anzahl")
                .hasMessageContaining("2");
        verify(apiKeyStore, never()).save(any());
    }

    @Test
    void createApiKeyTrimsNameAndStoresIt() {
        when(apiKeyStore.save(any())).thenReturn(null);

        authService.createApiKey("  my-key  ");

        verify(apiKeyStore).save(argThat(key -> "my-key".equals(key.name())));
    }

    @Test
    void hashTokenProducesConsistentResults() {
        String token = "consistent-token";
        String hash1 = authService.hashToken(token);
        String hash2 = authService.hashToken(token);

        assertThat(hash1).isEqualTo(hash2);
    }

    @Test
    void hashTokenProducesDifferentResultsForDifferentTokens() {
        String hash1 = authService.hashToken("token-a");
        String hash2 = authService.hashToken("token-b");

        assertThat(hash1).isNotEqualTo(hash2);
    }
}
