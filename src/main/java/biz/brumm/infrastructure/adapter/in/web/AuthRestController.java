package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.service.AuthService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST-API für API-Token-Verwaltung.
 * Bietet Endpunkte zum Erstellen, Auflisten und Löschen von API-Token.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthRestController {

    private static final String ERROR_KEY = "error";

    private final AuthService authService;

    public AuthRestController(AuthService authService) {
        this.authService = authService;
    }

    /**
     * Listet alle gespeicherten API-Token auf (ohne die tatsächlichen Token-Werte).
     */
    @GetMapping("/tokens")
    public ResponseEntity<List<Map<String, Object>>> listTokens() {
        List<Map<String, Object>> tokens = authService.listApiKeys().stream()
                .map(key -> Map.<String, Object>of(
                        "id", key.id(),
                        "name", key.name(),
                        "role", key.role(),
                        "createdAt", key.createdAt().toString()))
                .toList();
        return ResponseEntity.ok(tokens);
    }

    /**
     * Erstellt einen neuen API-Token. Der rohe Token wird nur einmalig in der Antwort ausgegeben.
     */
    @PostMapping("/tokens")
    public ResponseEntity<Map<String, String>> createToken(@RequestBody(required = false) Map<String, String> body) {
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of(ERROR_KEY, "Name ist erforderlich."));
        }
        String name = body.get("name");
        if (name == null || name.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(ERROR_KEY, "Name ist erforderlich."));
        }
        String role = body.get("role");
        String normalizedName = name.strip();
        String normalizedRole = role == null || role.isBlank() ? null : role.trim();
        String rawToken;
        try {
            rawToken = normalizedRole == null
                    ? authService.createApiKey(normalizedName)
                    : authService.createApiKey(normalizedName, normalizedRole);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(ERROR_KEY, e.getMessage()));
        }
        Map<String, String> response = new java.util.LinkedHashMap<>();
        response.put("token", rawToken);
        response.put("name", normalizedName);
        if (normalizedRole != null) {
            response.put("role", normalizedRole);
        }
        response.put("message", "Token wurde erstellt. Speichere ihn sicher — er wird nicht erneut angezeigt.");
        return ResponseEntity.ok(response);
    }

    /**
     * Löscht einen API-Token anhand seiner ID.
     */
    @DeleteMapping("/tokens/{id}")
    public ResponseEntity<Map<String, String>> deleteToken(@PathVariable String id) {
        authService.deleteApiKey(id);
        return ResponseEntity.ok(Map.of("status", "ok", "message", "Token gelöscht."));
    }
}
