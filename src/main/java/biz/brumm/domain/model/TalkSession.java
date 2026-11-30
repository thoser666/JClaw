package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Eine Talk-Session (P4-13 Realtime-Voice): browser-basiertes Talk mit
 * Mikrofon-Permission, geordneten Turns und Interruption-Recovery.
 *
 * @param id             Eindeutige Talk-Session-ID
 * @param contextId      Zugehörige JClaw-Konversation/Session (optional)
 * @param state          Talk-Status (IDLE, LISTENING, SPEAKING, INTERRUPTED, ENDED)
 * @param currentTurn    Wer gerade spricht ("user"/"agent" oder null)
 * @param micPermission  Mikrofon-Permission erteilt (Granted/Denied/Prompt)
 * @param interruptionCount Anzahl der Unterbrechungen (Interruption-Recovery)
 * @param createdAt      Erstellungszeitpunkt
 * @param endedAt        Beendigungszeitpunkt (optional)
 */
public record TalkSession(String id, String contextId,
                           TalkSession.State state, String currentTurn,
                           TalkSession.MicPermission micPermission,
                           int interruptionCount,
                           Instant createdAt, Instant endedAt) {

    public enum State {
        IDLE, LISTENING, SPEAKING, INTERRUPTED, ENDED
    }

    public enum MicPermission {
        GRANTED, DENIED, PROMPT
    }

    public TalkSession {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Talk-Session-ID erforderlich.");
        if (state == null) state = State.IDLE;
        if (micPermission == null) micPermission = MicPermission.PROMPT;
        if (createdAt == null) createdAt = Instant.now();
    }

    /**
     * Wechselt den aktuellen Sprecher im geordneten Turn-Taking.
     */
    public TalkSession withTurn(String nextTurn) {
        return new TalkSession(id, contextId, state, nextTurn, micPermission,
                interruptionCount, createdAt, endedAt);
    }

    /**
     * Markiert die Session als unterbrochen (Interruption-Recovery).
     */
    public TalkSession withInterruption() {
        return new TalkSession(id, contextId, State.INTERRUPTED, currentTurn, micPermission,
                interruptionCount + 1, createdAt, endedAt);
    }

    /**
     * Markiert die Session als beendet.
     */
    public TalkSession withEnded() {
        return new TalkSession(id, contextId, State.ENDED, null, micPermission,
                interruptionCount, createdAt, Instant.now());
    }
}