package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Objects;

/**
 * Konfiguration der Sandbox (Issue #67). Deny-by-Default: erst mit {@code enabled=true}
 * werden Shell-Befehle vor dem Prozessstart geprueft; {@code false} ist ein No-op.
 *
 * <p>Stufe 1 umfasst die Shell-Basissandbox mit Umgebungs-Allowlist,
 * Arbeitsverzeichnis-Pruefung und Befehls-Allowlist. Netzwerk- und OS-Isolation sowie die
 * Sidecar-Sandbox folgen in spaeteren Stufen.</p>
 *
 * @param enabled Schaltet die Sandbox frei (Standard: {@code false} = No-op).
 * @param shell   Einstellungen der Shell-Sandbox.
 */
@ConfigurationProperties(prefix = "jclaw.security.sandbox")
public record SandboxProperties(boolean enabled, Shell shell) {

    public SandboxProperties {
        shell = shell == null ? Shell.defaults() : shell;
    }

    public static SandboxProperties defaults() {
        return new SandboxProperties(false, Shell.defaults());
    }

    /**
     * Einstellungen der Shell-Sandbox.
     *
     * @param workdirRoots  Erlaubte Wurzeln fuer das Arbeitsverzeichnis (leer = nur das konfigurierte
     *                      {@code jclaw.agent.shelltool.workdir}).
     * @param allowCommands Erlaubte Befehle/Programme (leer = kein Befehl erlaubt, fail-closed).
     * @param envAllowlist  Zusaetzlich freigegebene Host-Umgebungsvariablen (leer = nur minimale
     *                      Standardumgebung ohne Secrets).
     */
    public record Shell(List<String> workdirRoots, List<String> allowCommands, List<String> envAllowlist) {

        public Shell {
            workdirRoots = normalize(workdirRoots);
            allowCommands = normalize(allowCommands);
            envAllowlist = normalize(envAllowlist);
        }

        public static Shell defaults() {
            return new Shell(List.of(), List.of(), List.of());
        }

        private static List<String> normalize(List<String> values) {
            if (values == null) {
                return List.of();
            }
            return values.stream()
                    .filter(Objects::nonNull)
                    .map(String::strip)
                    .filter(value -> !value.isEmpty())
                    .toList();
        }
    }
}
