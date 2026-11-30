package biz.brumm.domain.port.out;

import biz.brumm.domain.model.TalkSession;

/**
 * Port für Talk-Sessions (P4-13 Realtime-Voice).
 * <p>
 * Ermöglicht das Steuern von Talk-Sessions mit Mikrofon-Permission,
 * geordneten Turns und Interruption-Recovery. Die konkrete
 * Audio-Streaming-Implementierung (WebRTC / Google Live / OpenAI Realtime)
 * liegt außerhalb dieses Ports und wird clientseitig bzw. durch
 * platform-spezifische Adapter realisiert.
 */
public interface TalkPort {

    /**
     * Liefert die Talk-Session zur ID oder {@code null}.
     */
    TalkSession getSession(String sessionId);

    /**
     * Legt eine Talk-Session an oder überschreibt eine vorhandene.
     */
    void putSession(String sessionId, TalkSession session);

    /**
     * Entfernt die Talk-Session zur ID.
     */
    void removeSession(String sessionId);

    /**
     * @return alle Talk-Session-IDs
     */
    java.util.List<String> sessionIds();

    /**
     * @return Anzahl der aktiven Talk-Sessions
     */
    int size();
}