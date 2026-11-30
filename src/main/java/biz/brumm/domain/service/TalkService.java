package biz.brumm.domain.service;

import biz.brumm.domain.model.TalkSession;
import biz.brumm.domain.port.out.TalkPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/**
 * Service für Talk (Realtime-Voice) (P4-13).
 * <p>
 * Verwaltet Talk-Sessions mit Mikrofon-Permission, geordnetem Turn-Taking
 * (user <-> agent) und Interruption-Recovery. Der eigentliche Audio-Stream
 * (WebRTC / Google Live / OpenAI Realtime) wird clientseitig realisiert;
 * dieser Service hält den Zustand und koordiniert die Turns.
 *
 * <p>Feature-Gating: Der Talk-Service ist immer verfügbar (kein
 * Deny-by-Default), da er reine Zustandsverwaltung ohne externe API ist.
 * Die Audio-Implementierung ist clientseitig bzw. platform-spezifisch.
 */
@Service
public class TalkService {

    private static final Logger log = LoggerFactory.getLogger(TalkService.class);

    private final Map<String, TalkSession> sessions = new ConcurrentHashMap<>();
    private final TalkPort talkPort;

    public TalkService(TalkPort talkPort) {
        this.talkPort = talkPort;
    }

    /* ---------- Sessions ---------- */

    /**
     * Erstellt eine neue Talk-Session (Status IDLE, Permission PROMPT).
     *
     * @param contextId optionale zugehörige JClaw-Konversation/Session
     * @return die erstellte Talk-Session
     */
    public TalkSession createSession(String contextId) {
        TalkSession session = new TalkSession(
                UUID.randomUUID().toString(), contextId,
                TalkSession.State.IDLE, null,
                TalkSession.MicPermission.PROMPT, 0,
                Instant.now(), null);
        sessions.put(session.id(), session);
        talkPort.putSession(session.id(), session);
        log.info("Talk-Session erstellt: {} (contextId={})", session.id(), contextId);
        return session;
    }

    /**
     * @return die Talk-Session zur ID oder {@code null}
     */
    public TalkSession getSession(String sessionId) {
        return sessions.get(sessionId);
    }

    /**
     * @return alle Talk-Sessions
     */
    public List<TalkSession> listSessions() {
        return new ArrayList<>(sessions.values());
    }

    /**
     * Setzt die Mikrofon-Permission für eine Talk-Session.
     */
    public TalkSession setMicPermission(String sessionId, TalkSession.MicPermission permission) {
        TalkSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Talk-Session nicht gefunden: " + sessionId);
        }
        TalkSession updated = new TalkSession(session.id(), session.contextId(),
                session.state(), session.currentTurn(), permission,
                session.interruptionCount(), session.createdAt(), session.endedAt());
        sessions.put(sessionId, updated);
        talkPort.putSession(sessionId, updated);
        log.info("Mikrofon-Permission für Talk-Session {} gesetzt: {}", sessionId, permission);
        return updated;
    }

    /* ---------- Turn-Taking ---------- */

    /**
     * Wechselt den aktuellen Sprecher im geordneten Turn-Taking.
     *
     * @param sessionId Talk-Session-ID
     * @param nextTurn  nächster Sprecher ("user"/"agent")
     * @return die aktualisierte Talk-Session
     */
    public TalkSession takeTurn(String sessionId, String nextTurn) {
        TalkSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Talk-Session nicht gefunden: " + sessionId);
        }
        if (session.state() == TalkSession.State.ENDED) {
            throw new IllegalStateException("Talk-Session ist bereits beendet: " + sessionId);
        }
        TalkSession updated = session.withTurn(nextTurn);
        sessions.put(sessionId, updated);
        talkPort.putSession(sessionId, updated);
        log.info("Turn gewechselt bei Talk-Session {}: {} -> {}", sessionId,
                session.currentTurn(), nextTurn);
        return updated;
    }

    /* ---------- Interruption-Recovery ---------- */

    /**
     * Markiert die Talk-Session als unterbrochen (Interruption-Recovery).
     * Der Agent bricht seine aktuelle Antwort ab, der Nutzer kann erneut
     * sprechen. Die Session wechselt in den INTERRUPTED-Zustand.
     */
    public TalkSession interrupt(String sessionId) {
        TalkSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Talk-Session nicht gefunden: " + sessionId);
        }
        if (session.state() == TalkSession.State.ENDED) {
            throw new IllegalStateException("Talk-Session ist bereits beendet: " + sessionId);
        }
        TalkSession updated = session.withInterruption();
        sessions.put(sessionId, updated);
        talkPort.putSession(sessionId, updated);
        log.info("Interruption bei Talk-Session {} (Anzahl: {})", sessionId,
                updated.interruptionCount());
        return updated;
    }

    /**
     * Setzt eine unterbrochene Talk-Session wieder fort (Recovery).
     * Der Sprecher wechselt zurück zum Nutzer, damit dieser erneut
     * sprechen kann.
     */
    public TalkSession recover(String sessionId) {
        TalkSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Talk-Session nicht gefunden: " + sessionId);
        }
        if (session.state() != TalkSession.State.INTERRUPTED) {
            throw new IllegalStateException("Talk-Session ist nicht unterbrochen: " + session.state());
        }
        TalkSession updated = new TalkSession(session.id(), session.contextId(),
                TalkSession.State.LISTENING, "user",
                session.micPermission(), session.interruptionCount(),
                session.createdAt(), session.endedAt());
        sessions.put(sessionId, updated);
        talkPort.putSession(sessionId, updated);
        log.info("Interruption-Recovery bei Talk-Session {}: wieder im LISTENING-Zustand", sessionId);
        return updated;
    }

    /* ---------- Session lifecycle ---------- */

    /**
     * Beendet eine Talk-Session.
     */
    public TalkSession endSession(String sessionId) {
        TalkSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Talk-Session nicht gefunden: " + sessionId);
        }
        TalkSession updated = session.withEnded();
        sessions.put(sessionId, updated);
        talkPort.putSession(sessionId, updated);
        log.info("Talk-Session beendet: {}", sessionId);
        return updated;
    }

    /**
     * @return Anzahl der aktiven Talk-Sessions
     */
    public int size() {
        return sessions.size();
    }
}