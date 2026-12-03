package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Ein Screenshot, der von einem Computer-Use-Adapter erfasst wurde (P4-12).
 *
 * @param id          Eindeutige Screenshot-ID
 * @param sessionId   Zugehörige Session
 * @param imageData   Base64-kodierte Bilddaten (PNG/JPEG)
 * @param width       Bildbreite in Pixeln
 * @param height      Bildhöhe in Pixeln
 * @param format      Bildformat (z. B. "png", "jpeg")
 * @param capturedAt  Aufnahmezeitpunkt
 */
public record Screenshot(String id, String sessionId,
                          String imageData, int width, int height,
                          String format, Instant capturedAt) {

    public Screenshot {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Screenshot-ID erforderlich.");
        if (sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("Session-ID erforderlich.");
        if (imageData == null || imageData.isBlank()) throw new IllegalArgumentException("Bilddaten erforderlich.");
        if (width <= 0) throw new IllegalArgumentException("Breite muss > 0 sein.");
        if (height <= 0) throw new IllegalArgumentException("Höhe muss > 0 sein.");
        if (format == null || format.isBlank()) format = "png";
        if (capturedAt == null) capturedAt = Instant.now();
    }

    /**
     * Gibt an, ob die Bilddaten Base64-kodiert sind (Heuristik: nur Base64-Zeichen).
     */
    public boolean isBase64() {
        return imageData.matches("^[A-Za-z0-9+/]+={0,2}$");
    }
}