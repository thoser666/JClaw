package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Eine Computer-Use-Session (P4-12): steuert Desktop-GUI (Klick, Text-Eingabe,
 * Hotkey, Scroll, Screenshot) über einen plattform-spezifischen Adapter.
 *
 * @param id          Eindeutige Session-ID
 * @param contextId   Zugehörige JClaw-Konversation/Session (optional)
 * @param state       Session-Status (IDLE, RUNNING, INTERRUPTED, COMPLETED, FAILED)
 * @param currentActor Wer gerade steuert ("user"/"agent" oder null)
 * @param screenWidth  Aktuelle Bildschirmbreite in Pixeln (optional)
 * @param screenHeight Aktuelle Bildschirmhöhe in Pixeln (optional)
 * @param createdAt   Erstellungszeitpunkt
 * @param endedAt     Beendigungszeitpunkt (optional)
 */
public record ComputerUseSession(String id, String contextId,
                                  ComputerUseSession.State state, String currentActor,
                                  Integer screenWidth, Integer screenHeight,
                                  Instant createdAt, Instant endedAt) {

    public enum State {
        IDLE, RUNNING, INTERRUPTED, COMPLETED, FAILED
    }

    public ComputerUseSession {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Session-ID erforderlich.");
        if (state == null) state = State.IDLE;
        if (createdAt == null) createdAt = Instant.now();
    }

    /**
     * Wechselt den aktuellen Steuernden im geordneten Turn-Taking.
     */
    public ComputerUseSession withActor(String nextActor) {
        return new ComputerUseSession(id, contextId, state, nextActor,
                screenWidth, screenHeight, createdAt, endedAt);
    }

    /**
     * Markiert die Session als unterbrochen (Interruption-Recovery).
     */
    public ComputerUseSession withInterruption() {
        return new ComputerUseSession(id, contextId, State.INTERRUPTED, currentActor,
                screenWidth, screenHeight, createdAt, endedAt);
    }

    /**
     * Markiert die Session als abgeschlossen.
     */
    public ComputerUseSession withCompleted() {
        return new ComputerUseSession(id, contextId, State.COMPLETED, null,
                screenWidth, screenHeight, createdAt, Instant.now());
    }

    /**
     * Markiert die Session als fehlgeschlagen.
     */
    public ComputerUseSession withFailed() {
        return new ComputerUseSession(id, contextId, State.FAILED, null,
                screenWidth, screenHeight, createdAt, Instant.now());
    }
}