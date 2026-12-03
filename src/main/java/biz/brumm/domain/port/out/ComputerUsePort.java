package biz.brumm.domain.port.out;

import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.Screenshot;

/**
 * Port für die Computer-Use-Steuerung (P4-12).
 * <p>
 * Die konkrete plattform-spezifische GUI-Automation (Windows AutoIt/Win32,
 * macOS Accessibility, Linux X11/xdotool) liegt außerhalb dieses Ports und
 * wird durch platform-spezifische Adapter realisiert. Dieser Port definiert
 * nur die vertragliche Schnittstelle.
 */
public interface ComputerUsePort {

    /**
     * Erfasst einen Screenshot des aktuellen Bildschirms.
     */
    Screenshot screenshot(String sessionId);

    /**
     * Führt einen Mausklick auf den angegebenen Koordinaten aus.
     */
    void click(String sessionId, int x, int y);

    /**
     * Gibt Text an der aktuellen Fokus-Position ein.
     */
    void type(String sessionId, String text);

    /**
     * Drückt eine Tastenkombination (z. B. "ctrl+c", "cmd+space").
     */
    void hotkey(String sessionId, String keys);

    /**
     * Scrollt an der angegebenen Position.
     *
     * @param scrollX horizontale Scroll-Richtung (-1, 0, 1)
     * @param scrollY vertikale Scroll-Richtung (-1, 0, 1)
     */
    void scroll(String sessionId, int x, int y, int scrollX, int scrollY);

    /**
     * Liefert die aktuelle Bildschirm-Auflösung.
     */
    int[] screenResolution(String sessionId);
}