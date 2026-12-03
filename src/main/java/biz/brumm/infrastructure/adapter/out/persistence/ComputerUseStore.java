package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.model.Screenshot;
import biz.brumm.domain.port.out.ComputerUsePort;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * In-Memory-Implementierung des {@link ComputerUsePort} (P4-12).
 * <p>
 * Hält Sessions, Befehls-Warteschlangen und Screenshots im JVM-Speicher.
 * Keine externe Abhängigkeit. Die eigentliche GUI-Automation
 * (xdotool/AutoIt/Accessibility) wird hier nicht implementiert — dieser
 * Store dient als Platzhalter für den hermetischen Server-seitigen Kern.
 */
@Component
public class ComputerUseStore implements ComputerUsePort {

    private final Map<String, ComputerUseSession> sessions = new LinkedHashMap<>();
    private final Map<String, List<ComputerUseCommand>> commands = new LinkedHashMap<>();
    private final Map<String, Screenshot> screenshots = new LinkedHashMap<>();

    @Override
    public Screenshot screenshot(String sessionId) {
        // Platzhalter: echter Adapter liefert echte Bilddaten
        return new Screenshot(
                java.util.UUID.randomUUID().toString(), sessionId,
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
                1, 1, "png", java.time.Instant.now());
    }

    @Override
    public void click(String sessionId, int x, int y) {
        // No-op Platzhalter
    }

    @Override
    public void type(String sessionId, String text) {
        // No-op Platzhalter
    }

    @Override
    public void hotkey(String sessionId, String keys) {
        // No-op Platzhalter
    }

    @Override
    public void scroll(String sessionId, int x, int y, int scrollX, int scrollY) {
        // No-op Platzhalter
    }

    @Override
    public int[] screenResolution(String sessionId) {
        return new int[]{1920, 1080};
    }
}