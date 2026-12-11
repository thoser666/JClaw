package biz.brumm.infrastructure.adapter.out.hook;

import biz.brumm.config.HookProperties;
import biz.brumm.domain.model.Hook;
import biz.brumm.domain.model.HookContext;
import biz.brumm.domain.model.HookResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests für {@link HookScriptExecutor}.
 * <p>
 * Der Executor ruft den Script-Pfad direkt über {@code ProcessBuilder} auf (ohne Shell dazwischen).
 * Die Scripts werden deshalb passend zur laufenden Plattform erzeugt: unter Windows eine
 * {@code .bat}-Datei, auf Linux/macOS ein POSIX-Shell-Script mit Shebang und Ausführungsrecht.
 */
class HookScriptExecutorTest {

    @TempDir
    Path tempDir;

    private HookProperties properties;
    private HookScriptExecutor executor;

    @BeforeEach
    void setUp() {
        properties = new HookProperties(tempDir.toString(), true, 5, List.of());
        executor = new HookScriptExecutor(properties);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /**
     * Legt ein ausführbares Hook-Script für die laufende Plattform an.
     *
     * @param windowsBody Rumpf für die {@code .bat}-Variante (wird nur unter Windows geschrieben)
     * @param posixBody   Rumpf für das Shell-Script (Shebang wird vorangestellt)
     */
    private Path createScript(String baseName, String windowsBody, String posixBody) throws IOException {
        if (isWindows()) {
            Path script = tempDir.resolve(baseName + ".bat");
            Files.writeString(script, windowsBody);
            return script;
        }

        Path script = tempDir.resolve(baseName);
        Files.writeString(script, "#!/bin/sh\n" + posixBody);
        if (Files.getFileAttributeView(script, PosixFileAttributeView.class) != null) {
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        }
        return script;
    }

    private String batCommand(String command) {
        return "cmd.exe /c " + command;
    }

    @Test
    void executeReturnsProceedOnExitZero() throws IOException {
        Path script = createScript("run", batCommand("exit /b 0"), "exit 0\n");
        Hook hook = new Hook("test", "before_agent_run", 10, script, "");
        HookContext context = HookContext.forStage("before_agent_run");

        HookResult result = executor.execute(hook, context);

        assertThat(result.allowed()).isTrue();
        assertThat(result.hookName()).isEqualTo("test");
    }

    @Test
    void executeReturnsBlockOnNonZeroExit() throws IOException {
        Path script = createScript("run", batCommand("echo blocked & exit /b 1"), "echo blocked\nexit 1\n");
        Hook hook = new Hook("test", "before_agent_run", 10, script, "");
        HookContext context = HookContext.forStage("before_agent_run");

        HookResult result = executor.execute(hook, context);

        assertThat(result.allowed()).isFalse();
        assertThat(result.hookName()).isEqualTo("test");
        // Abgrenzung zum IOException-Pfad: das Script muss wirklich gelaufen sein und
        // mit Exit-Code != 0 geendet haben — nicht am Start gescheitert.
        assertThat(result.output())
                .as("Blockierung muss aus dem Exit-Code des Scripts stammen, nicht aus einem Startfehler")
                .contains("blocked")
                .doesNotContain("IOException");
    }

    @Test
    void executePassesEnvironmentVariables() throws IOException {
        Path script = createScript("run", batCommand("echo %JCLAW_HOOK_STAGE%"), "echo \"$JCLAW_HOOK_STAGE\"\n");
        Hook hook = new Hook("test", "before_agent_run", 10, script, "");
        HookContext context = HookContext.forAgentRun("before_agent_run", "test prompt", "s1");

        HookResult result = executor.execute(hook, context);

        assertThat(result.allowed()).isTrue();
        assertThat(result.output()).contains("before_agent_run").doesNotContain("IOException");
    }

    @Test
    void executeHandlesTimeout() throws IOException {
        Path script = createScript("run",
                batCommand("ping -n 11 127.0.0.1 >nul & echo ok"),
                "sleep 5\necho ok\n");
        HookProperties shortTimeout = new HookProperties(tempDir.toString(), true, 1, List.of());
        HookScriptExecutor shortExecutor = new HookScriptExecutor(shortTimeout);
        Hook hook = new Hook("test", "before_agent_run", 10, script, "");
        HookContext context = HookContext.forStage("before_agent_run");

        HookResult result = shortExecutor.execute(hook, context);

        assertThat(result.allowed()).isFalse();
        assertThat(result.output()).contains("Timeout").doesNotContain("IOException");
    }
}
