package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.TalkSession;
import biz.brumm.domain.port.out.TalkPort;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * In-Memory-Implementierung des {@link TalkPort} (P4-13 Realtime-Voice).
 * <p>
 * Hält Talk-Sessions im JVM-Speicher. Keine externe Abhängigkeit.
 */
@Component
public class TalkStore implements TalkPort {

    private final Map<String, TalkSession> store = new LinkedHashMap<>();

    @Override
    public TalkSession getSession(String sessionId) {
        return store.get(sessionId);
    }

    @Override
    public void putSession(String sessionId, TalkSession session) {
        if (sessionId == null || session == null) {
            return;
        }
        store.put(sessionId, session);
    }

    @Override
    public void removeSession(String sessionId) {
        store.remove(sessionId);
    }

    @Override
    public List<String> sessionIds() {
        return new ArrayList<>(store.keySet());
    }

    @Override
    public int size() {
        return store.size();
    }

    /**
     * @return alle Talk-Sessions (für Diagnose/Tests)
     */
    public Map<String, TalkSession> allSessions() {
        return Map.copyOf(store);
    }
}