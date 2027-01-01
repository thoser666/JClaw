package biz.brumm.infrastructure.adapter.out.ai.tool;

import biz.brumm.config.SandboxProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuditService;
import biz.brumm.infrastructure.process.MinimalEnvironment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ShellToolTest {

    @TempDir
    Path tempDir;

    private ShellTool tool() {
        return new ShellTool(tempDir, Duration.ofSeconds(30), 10_000);
    }

    private boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    @Test
    void runCommandReturnsOutput() {
        assertThat(tool().runCommand("echo hello")).contains("hello");
    }

    @Test
    void runCommandRejectsBlankCommand() {
        assertThat(tool().runCommand(" ")).isEqualTo("Fehler: Befehl darf nicht leer sein.");
    }

    @Test
    void runCommandReportsNonZeroExitCode() {
        String result = tool().runCommand("exit 3");

        assertThat(result).contains("Exit-Code 3");
    }

    @Test
    void runCommandEnforcesTimeout() throws IOException {
        String command = isWindows() ? "ping -n 10 127.0.0.1 > nul" : "sleep 5";
        Path isolatedWorkdir = Files.createTempDirectory("jclaw-timeout-");
        ShellTool strictTool = new ShellTool(isolatedWorkdir, Duration.ofSeconds(1), 10_000);

        assertThat(strictTool.runCommand(command)).contains("Zeitlimit");
    }

    @Test
    void runCommandTruncatesLargeOutput() {
        String command = isWindows() ? "for /L %i in (1,1,50) do @echo line" : "seq 1 50";
        ShellTool truncatingTool = new ShellTool(tempDir, Duration.ofSeconds(30), 20);

        assertThat(truncatingTool.runCommand(command)).contains("... (Ausgabe gekuerzt)");
    }

    @Test
    void runCommandUsesConfiguredWorkdir() throws IOException {
        Files.writeString(tempDir.resolve("marker.txt"), "x", StandardCharsets.UTF_8);
        String command = isWindows() ? "dir /b" : "ls -1";

        assertThat(tool().runCommand(command)).contains("marker.txt");
    }

    @Test
    void runCommandDoesNotInheritHostEnvironment() {
        String output = tool().runCommand(isWindows() ? "set" : "env");
        String minimalPath = MinimalEnvironment.create().get("PATH");

        assertThat(output)
                .contains("PATH=" + minimalPath)
                .doesNotContain("GITHUB_TOKEN=")
                .doesNotContain("OPENAI_API_KEY=")
                .doesNotContain("AWS_SECRET_ACCESS_KEY=");
        if (isWindows()) {
            assertThat(output)
                    .contains("SystemRoot=")
                    .doesNotContain("USERPROFILE=")
                    .doesNotContain("APPDATA=")
                    .doesNotContain("LOCALAPPDATA=");
        } else {
            assertThat(output)
                    .doesNotContain("HOME=")
                    .doesNotContain("USER=")
                    .doesNotContain("SSH_AUTH_SOCK=");
        }
    }

    @Test
    void runCommandPassesAllowlistedHostEnvironment() {
        ShellTool allowlisted = new ShellTool(tempDir, Duration.ofSeconds(30), 10_000, List.of("PATH"));

        String output = allowlisted.runCommand(isWindows() ? "set" : "env");
        String pathValue = output.lines()
                .filter(line -> line.regionMatches(true, 0, "PATH=", 0, 5))
                .map(line -> line.substring(5))
                .findFirst()
                .orElse("");

        assertThat(pathValue).isEqualTo(System.getenv("PATH"));
        assertThat(output)
                .doesNotContain("GITHUB_TOKEN=")
                .doesNotContain("OPENAI_API_KEY=");
    }

    @Test
    void runCommandRejectsOverlyLongCommand() {
        assertThat(tool().runCommand("x".repeat(501)))
                .isEqualTo("Fehler: Befehl zu lang (max 500 Zeichen).");
    }

    private SandboxProperties sandbox(List<String> roots, List<String> commands, List<String> envAllowlist) {
        return new SandboxProperties(true, new SandboxProperties.Shell(roots, commands, envAllowlist));
    }

    private ShellTool sandboxedTool(Path workdir, List<String> shellToolAllowlist, SandboxProperties sandbox,
                                    AuditService audit) {
        return new ShellTool(workdir, Duration.ofSeconds(30), 10_000, shellToolAllowlist, sandbox, audit, null);
    }

    private String pathFromEnvironmentOutput(String output) {
        return output.lines()
                .filter(line -> line.regionMatches(true, 0, "PATH=", 0, 5))
                .map(line -> line.substring(5))
                .findFirst()
                .orElse("");
    }

    @Test
    void sandboxBlocksCommandBeforeProcessStartAndAudits() {
        AuditService audit = mock(AuditService.class);
        ShellTool tool = sandboxedTool(tempDir, List.of(),
                sandbox(List.of(tempDir.toString()), List.of("echo"), List.of()), audit);

        assertThat(tool.runCommand("echo sandbox-ok")).contains("sandbox-ok");
        verifyNoInteractions(audit);

        assertThat(tool.runCommand(isWindows() ? "dir /b" : "ls"))
                .isEqualTo("Fehler: Sandbox blockiert: Befehl ist nicht in der Allowlist erlaubt.");
        verify(audit).recordBestEffort(eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), eq(isWindows() ? "dir" : "ls"),
                org.mockito.ArgumentMatchers.argThat(metadata -> "command-not-allowed".equals(metadata.get("reason"))));
    }

    @Test
    void sandboxBlocksWorkdirOutsideRootsBeforeStart() {
        AuditService audit = mock(AuditService.class);
        Path root = tempDir.resolve("root");
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        ShellTool tool = sandboxedTool(tempDir, List.of(),
                sandbox(List.of(root.toString()), List.of("echo"), List.of()), audit);

        assertThat(tool.runCommand("echo hello"))
                .isEqualTo("Fehler: Sandbox blockiert: Arbeitsverzeichnis liegt ausserhalb der erlaubten Wurzeln.");
        verify(audit).recordBestEffort(eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.argThat(metadata -> "workdir-outside-roots".equals(metadata.get("reason"))));
    }

    @Test
    void sandboxEnvironmentAllowlistOverridesShellToolAllowlist() {
        String command = isWindows() ? "set" : "env";
        ShellTool tool = sandboxedTool(tempDir, List.of("PATH"),
                sandbox(List.of(tempDir.toString()), List.of(command), List.of()), mock(AuditService.class));

        String output = tool.runCommand(command);

        assertThat(pathFromEnvironmentOutput(output)).isEqualTo(MinimalEnvironment.create().get("PATH"));
        assertThat(output)
                .doesNotContain("GITHUB_TOKEN=")
                .doesNotContain("OPENAI_API_KEY=");
    }

    @Test
    void sandboxEnvironmentAllowlistPassesAllowedHostVariable() {
        String command = isWindows() ? "set" : "env";
        ShellTool tool = sandboxedTool(tempDir, List.of(),
                sandbox(List.of(tempDir.toString()), List.of(command), List.of("PATH")), mock(AuditService.class));

        String output = tool.runCommand(command);

        assertThat(pathFromEnvironmentOutput(output)).isEqualTo(System.getenv("PATH"));
        assertThat(output)
                .doesNotContain("GITHUB_TOKEN=")
                .doesNotContain("OPENAI_API_KEY=");
    }

    @Test
    void disabledSandboxKeepsExistingBehavior() {
        AuditService audit = mock(AuditService.class);
        SandboxProperties disabled = new SandboxProperties(false,
                new SandboxProperties.Shell(List.of(), List.of(), List.of()));
        ShellTool tool = sandboxedTool(tempDir, List.of(), disabled, audit);

        assertThat(tool.runCommand("echo hello")).contains("hello");
        verifyNoInteractions(audit);
    }
}
