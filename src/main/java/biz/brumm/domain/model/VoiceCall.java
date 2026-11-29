package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Ein Voice-Call (P4-14) mit Call-Turn-Taking: Ein Anruf wechselt zwischen
 * den Teilnehmern ab, jede Seite kann Text senden der als TTS an die andere
 * Seite ausgespielt wird.
 *
 * @param id           Eindeutige Call-ID
 * @param sessionId    Zugehörige JClaw-Session (optional)
 * @param personaId    Verwendete TTS-Persona (optional)
 * @param state        Call-Status (RINGING, ACTIVE, ENDED, FAILED)
 * @param currentTurn  Wer gerade spricht ("caller"/"callee" oder null)
 * @param createdAt    Erstellungszeitpunkt
 * @param endedAt      Beendigungszeitpunkt (optional)
 */
public record VoiceCall(String id, String sessionId, String personaId,
                         VoiceCall.State state, String currentTurn,
                         Instant createdAt, Instant endedAt) {

    public enum State {
        RINGING, ACTIVE, ENDED, FAILED
    }

    public VoiceCall {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Call-ID erforderlich.");
        if (state == null) state = State.RINGING;
        if (createdAt == null) createdAt = Instant.now();
    }

    /**
     * Wechselt den aktuellen Sprecher im Turn-Taking.
     */
    public VoiceCall withTurn(String nextTurn) {
        return new VoiceCall(id, sessionId, personaId, state, nextTurn, createdAt, endedAt);
    }

    /**
     * Markiert den Call als beendet.
     */
    public VoiceCall withEnded() {
        return new VoiceCall(id, sessionId, personaId, State.ENDED, null, createdAt, Instant.now());
    }

    /**
     * Markiert den Call als fehlgeschlagen.
     */
    public VoiceCall withFailed() {
        return new VoiceCall(id, sessionId, personaId, State.FAILED, null, createdAt, Instant.now());
    }
}