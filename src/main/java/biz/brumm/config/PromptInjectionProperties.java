package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Konfiguration des Prompt-Injection-Schutzes (P4-09).
 *
 * @param enabled  Deny-by-Default: erst mit {@code true} werden externe Inhalte geprueft
 *                 und als untrusted Daten markiert.
 * @param mode     Reaktion auf einen Befund: {@code warn} protokolliert und laeuft weiter,
 *                 {@code block} beendet den Lauf vor dem naechsten Modell-/Tool-Aufruf.
 *                 Ohne Angabe gilt {@code warn}.
 * @param patterns Optionale zusaetzliche Regex-Muster fuer Betreiber (Regel-IDs CUSTOM-1..n).
 */
@ConfigurationProperties(prefix = "jclaw.security.prompt-injection")
public record PromptInjectionProperties(boolean enabled, Mode mode, List<String> patterns) {

    public PromptInjectionProperties {
        mode = (mode == null) ? Mode.WARN : mode;
        patterns = (patterns == null) ? List.of() : List.copyOf(patterns);
    }

    /** Reaktion auf einen Prompt-Injection-Befund. */
    public enum Mode {
        WARN,
        BLOCK
    }
}
