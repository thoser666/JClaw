package biz.brumm.infrastructure.process;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Minimale, nicht vom Host geerbte Prozessumgebung fuer das Shell-Werkzeug und den
 * Node-Sidecar (Sicherheits-Baseline aus Issue #67).
 * <p>
 * Kindprozesse erhalten nur systemnotwendige Variablen (Pfad, Temp-Verzeichnis, unter
 * Windows zusaetzlich {@code SystemRoot}, {@code SystemDrive}, {@code COMSPEC} und
 * {@code PATHEXT}). Host-Variablen wie Tokens, API-Keys, Proxy-Zugangsdaten oder
 * Profilpfade werden nicht weitergegeben. Ueber eine Allowlist lassen sich einzelne
 * Host-Variablen (z. B. {@code PATH} oder Tool-Pfade) bewusst freigeben; die
 * vollstaendige Sandbox folgt spaeter.
 */
public final class MinimalEnvironment {

    /** Sicherer Standard-PATH auf Unix-Systemen. */
    public static final String UNIX_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"; // NOSONAR - fester Standard-PATH, keine konfigurierbare URI
    /** Standard-Endungen ausfuehrbarer Dateien unter Windows. */
    public static final String WINDOWS_PATH_EXTENSIONS = ".COM;.EXE;.BAT;.CMD";
    /** Rueckfall fuer das Windows-Verzeichnis, wenn die Host-Variable fehlt. */
    public static final String WINDOWS_SYSTEM_ROOT_DEFAULT = "C:\\Windows";

    private MinimalEnvironment() {
    }

    /** Erzeugt die minimale Umgebung aus den Host-Variablen des laufenden Prozesses. */
    public static Map<String, String> create() {
        return create(List.of());
    }

    /** Erzeugt die minimale Umgebung und uebernimmt die in {@code allowedVariables} genannten Host-Variablen. */
    public static Map<String, String> create(List<String> allowedVariables) {
        return create(System.getenv(), System.getProperty("os.name", ""), System.getProperty("java.io.tmpdir", ""),
                allowedVariables);
    }

    /**
     * Testbare Variante: Aus {@code hostEnv} werden nur systemnotwendige Variablen uebernommen;
     * Secrets und sonstige Host-Variablen bleiben aussen vor.
     */
    public static Map<String, String> create(Map<String, String> hostEnv, String osName, String tempDir) {
        return create(hostEnv, osName, tempDir, List.of());
    }

    /**
     * Testbare Variante mit Allowlist: Zusaetzlich zu den Basisvariablen werden die in
     * {@code allowedVariables} genannten Host-Variablen uebernommen. Steht eine Basisvariable
     * (z. B. {@code PATH}) auf der Allowlist, gewinnt der Host-Wert. Unter Windows wird der
     * Name ohne Ruecksicht auf Gross-/Kleinschreibung verglichen.
     */
    public static Map<String, String> create(Map<String, String> hostEnv, String osName, String tempDir,
                                             List<String> allowedVariables) {
        Map<String, String> host = hostEnv == null ? Map.of() : hostEnv;
        boolean windows = isWindows(osName);
        Map<String, String> env = new LinkedHashMap<>();
        if (windows) {
            String systemRoot = host.getOrDefault("SystemRoot", WINDOWS_SYSTEM_ROOT_DEFAULT);
            if (systemRoot.isBlank()) {
                systemRoot = WINDOWS_SYSTEM_ROOT_DEFAULT;
            }
            env.put("SystemRoot", systemRoot);
            env.put("SystemDrive", systemRoot.length() >= 2 ? systemRoot.substring(0, 2) : "C:");
            env.put("COMSPEC", systemRoot + "\\System32\\cmd.exe");
            env.put("PATH", systemRoot + "\\System32;" + systemRoot);
            env.put("PATHEXT", WINDOWS_PATH_EXTENSIONS);
            putTempDir(env, "TEMP", "TMP", tempDir);
        } else {
            env.put("PATH", UNIX_PATH);
            putTempDir(env, "TMPDIR", "TMPDIR", tempDir);
        }
        copyAllowedVariables(env, host, allowedVariables, windows);
        return Map.copyOf(env);
    }

    /** Ersetzt die geerbte Umgebung des Prozesses durch die minimale Umgebung. */
    public static void applyTo(ProcessBuilder processBuilder) {
        applyTo(processBuilder, List.of());
    }

    /** Ersetzt die geerbte Umgebung durch die minimale Umgebung plus freigegebene Host-Variablen. */
    public static void applyTo(ProcessBuilder processBuilder, List<String> allowedVariables) {
        Map<String, String> env = processBuilder.environment();
        env.clear();
        env.putAll(create(allowedVariables));
    }

    private static void copyAllowedVariables(Map<String, String> env, Map<String, String> host,
                                             List<String> allowedVariables, boolean windows) {
        if (allowedVariables == null) {
            return;
        }
        for (String allowed : allowedVariables) {
            if (allowed == null || allowed.isBlank()) {
                continue;
            }
            String hostKey = findKey(host, allowed.trim(), windows);
            if (hostKey == null || host.get(hostKey) == null) {
                continue;
            }
            String existingKey = findKey(env, hostKey, windows);
            env.put(existingKey != null ? existingKey : hostKey, host.get(hostKey));
        }
    }

    private static String findKey(Map<String, String> map, String name, boolean windows) {
        if (!windows) {
            return map.containsKey(name) ? name : null;
        }
        for (String key : map.keySet()) {
            if (key != null && key.equalsIgnoreCase(name)) {
                return key;
            }
        }
        return null;
    }

    private static boolean isWindows(String osName) {
        return osName != null && osName.toLowerCase(Locale.ROOT).contains("win");
    }

    private static void putTempDir(Map<String, String> env, String firstKey, String secondKey, String tempDir) {
        if (tempDir == null || tempDir.isBlank()) {
            return;
        }
        env.put(firstKey, tempDir);
        env.put(secondKey, tempDir);
    }
}
