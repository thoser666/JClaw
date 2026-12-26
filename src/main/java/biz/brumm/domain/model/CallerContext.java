package biz.brumm.domain.model;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Identitaet und Rechte des urspruenglichen Aufrufers (P4-31).
 *
 * <p>Der Kontext wird beim Eintritt einer Anfrage erfasst und von Hintergrundarbeit,
 * Cron-Jobs, Follow-ups und Sub-Agenten geerbt. Er begrenzt drei Dinge:</p>
 * <ul>
 *   <li><b>Rechte:</b> {@code allowedTools} (null = nur die globale Tool-Policy, sonst nur
 *       die genannten Werkzeuge),</li>
 *   <li><b>Sandbox-Regeln:</b> Shell-Ausfuehrung und Dateischreibzugriff,</li>
 *   <li><b>Kommunikationsgrenzen:</b> {@code allowedChannels} (null = jeder Channel, leer =
 *       kein ausgehender Versand, sonst nur die genannten Channel-IDs).</li>
 * </ul>
 *
 * <p>{@link #system()} ist uneingeschraenkt und steht fuer interne oder lokale Aufrufe ohne
 * Einschraenkungen. {@link #denyAll(String)} ist der fail-closed-Kontext fuer unbekannte
 * Rollen oder unlesbare gespeicherte Kontexte.</p>
 */
public record CallerContext(String actor, Set<String> allowedTools, boolean shellAllowed,
                            boolean fileWriteAllowed, Set<String> allowedChannels) {

    public static final String SYSTEM_ACTOR = "system";
    public static final String TOOL_SHELL = "runCommand";
    public static final String TOOL_WRITE_FILE = "writeFile";
    public static final String TOOL_APPLY_PATCH = "apply_patch";

    public CallerContext {
        if (actor == null || actor.isBlank()) {
            actor = SYSTEM_ACTOR;
        }
        allowedTools = normalize(allowedTools);
        allowedChannels = normalize(allowedChannels);
    }

    /** Uneingeschraenkter Kontext fuer interne oder lokale Aufrufe. */
    public static CallerContext system() {
        return new CallerContext(SYSTEM_ACTOR, null, true, true, null);
    }

    /** Fail-closed-Kontext: keine Werkzeuge, keine Shell, kein Dateischreiben, keine Channels. */
    public static CallerContext denyAll(String actor) {
        return new CallerContext(actor, Set.of(), false, false, Set.of());
    }

    public CallerContext withActor(String newActor) {
        return new CallerContext(newActor, allowedTools, shellAllowed, fileWriteAllowed, allowedChannels);
    }

    /**
     * Prueft, ob das Werkzeug fuer diesen Aufrufer erlaubt ist. Sandbox-Regeln schraenken
     * {@code runCommand}, {@code writeFile} und {@code apply_patch} zusaetzlich ein.
     */
    public boolean allowsTool(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return false;
        }
        if (TOOL_SHELL.equals(toolName) && !shellAllowed) {
            return false;
        }
        if ((TOOL_WRITE_FILE.equals(toolName) || TOOL_APPLY_PATCH.equals(toolName)) && !fileWriteAllowed) {
            return false;
        }
        return allowedTools == null || allowedTools.contains(toolName);
    }

    /** Prueft die Kommunikationsgrenze fuer ausgehende Nachrichten an einen Channel. */
    public boolean allowsChannel(String channelId) {
        if (channelId == null || channelId.isBlank()) {
            return false;
        }
        return allowedChannels == null || allowedChannels.contains(channelId);
    }

    private static Set<String> normalize(Set<String> values) {
        if (values == null) {
            return null;
        }
        Set<String> result = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                result.add(value.trim());
            }
        }
        return Set.copyOf(result);
    }
}
