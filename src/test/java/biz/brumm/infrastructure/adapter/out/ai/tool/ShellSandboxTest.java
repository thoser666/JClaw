package biz.brumm.infrastructure.adapter.out.ai.tool;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.SandboxProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.CredentialLeakGuard;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ShellSandboxTest {

    @TempDir
    Path tempDir;

    private final AuditService audit = mock(AuditService.class);

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static SandboxProperties enabled(List<String> roots, List<String> commands) {
        return new SandboxProperties(true, new SandboxProperties.Shell(roots, commands, List.of()));
    }

    private ShellSandbox sandbox(Path workdir, SandboxProperties properties) {
        return new ShellSandbox(properties, workdir, audit, null);
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> captureBlocked(String expectedReference) {
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit, org.mockito.Mockito.atLeastOnce()).recordBestEffort(
                eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), eq(expectedReference), metadata.capture());
        return metadata.getValue();
    }

    private Path workdirInside(Path root) throws IOException {
        return Files.createDirectories(root.resolve("work"));
    }

    @Test
    void disabledSandboxAllowsEverythingWithoutAudit() {
        ShellSandbox sandbox = new ShellSandbox(SandboxProperties.defaults(), tempDir, audit, null);

        assertThat(sandbox.isEnabled()).isFalse();
        assertThat(sandbox.checkAndAudit("echo a; echo b")).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void emptyWorkdirRootsAllowOnlyConfiguredWorkdir() throws IOException {
        Path work = workdirInside(tempDir);
        ShellSandbox sandbox = sandbox(work, enabled(List.of(), List.of("echo")));

        assertThat(sandbox.checkAndAudit("echo hello")).isNull();
        assertThat(sandbox.checkAndAudit("echo ../outside.txt"))
                .contains("Pfad liegt ausserhalb der erlaubten Wurzeln.");
        verify(audit).recordBestEffort(eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), eq("../outside.txt"),
                org.mockito.ArgumentMatchers.argThat(
                        metadata -> "path-outside-roots".equals(metadata.get("reason"))));
    }

    @Test
    void allowlistedCommandIsAllowedWithoutAudit() throws IOException {
        Path work = workdirInside(tempDir);
        ShellSandbox sandbox = sandbox(work, enabled(List.of(tempDir.toString()), List.of("echo")));

        assertThat(sandbox.isEnabled()).isTrue();
        assertThat(sandbox.checkAndAudit("echo hello")).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void emptyAllowlistBlocksEveryCommand() throws IOException {
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of()));

        String result = sandbox.checkAndAudit("echo hello");

        assertThat(result).isEqualTo("Fehler: Sandbox blockiert: Befehl ist nicht in der Allowlist erlaubt.");
        Map<String, String> metadata = captureBlocked("echo");
        assertThat(metadata)
                .containsEntry("component", "shell")
                .containsEntry("reason", "command-not-allowed")
                .containsEntry("tool", "runCommand");
    }

    @Test
    void blockCommandNotInAllowlist() throws IOException {
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of("git")));

        String result = sandbox.checkAndAudit("echo hello");

        assertThat(result).contains("Befehl ist nicht in der Allowlist erlaubt.");
        assertThat(captureBlocked("echo")).containsEntry("reason", "command-not-allowed");
    }

    @Test
    void blockShellMetacharactersAndSubstitution() throws IOException {
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of("echo")));
        List<String> blocked = List.of(
                "echo a; echo b",
                "echo a && echo b",
                "echo a || echo b",
                "echo a | cat",
                "echo a > out.txt",
                "echo a < in.txt",
                "echo $(id)",
                "echo `id`",
                "echo a\necho b");

        for (String command : blocked) {
            assertThat(sandbox.checkAndAudit(command))
                    .as("Befehl muss blockiert sein: %s", command)
                    .contains("Shell-Metazeichen");
        }

        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit, org.mockito.Mockito.atLeastOnce()).recordBestEffort(
                eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), eq("echo"), metadata.capture());
        assertThat(metadata.getAllValues())
                .allSatisfy(values -> assertThat(values).containsEntry("reason", "shell-metacharacter"));
    }

    @Test
    void allowQuotedMetacharactersAsLiteralArguments() throws IOException {
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of("echo")));

        assertThat(sandbox.checkAndAudit("echo \"a;b\"")).isNull();
        assertThat(sandbox.checkAndAudit("echo 'a;b'")).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void allowEscapedCharacterOnUnix() throws IOException {
        Assumptions.assumeFalse(isWindows(), "Unter Windows ist der Backslash kein Escape-Zeichen.");
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of("echo")));

        assertThat(sandbox.checkAndAudit("echo a\\;b")).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void allowDoubleQuotedPathInsideWorkdir() throws IOException {
        Path work = workdirInside(tempDir);
        Files.writeString(work.resolve("file.txt"), "x");
        ShellSandbox sandbox = sandbox(work, enabled(List.of(work.toString()), List.of("cat")));

        assertThat(sandbox.checkAndAudit("cat \"file.txt\"")).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void blockUnclosedQuotesAndTrailingEscape() throws IOException {
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of("echo")));

        assertThat(sandbox.checkAndAudit("echo \"hi")).contains("Shell-Syntax ist ungueltig");
        assertThat(sandbox.checkAndAudit("echo 'hi")).contains("Shell-Syntax ist ungueltig");
        if (!isWindows()) {
            assertThat(sandbox.checkAndAudit("echo hi\\")).contains("Shell-Syntax ist ungueltig");
        }
        assertThat(captureBlocked("echo")).containsEntry("reason", "shell-syntax");
    }

    @Test
    void blockEmptyCommand() throws IOException {
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of("echo")));

        String result = sandbox.checkAndAudit("   ");

        assertThat(result).contains("Befehl darf nicht leer sein.");
        assertThat(captureBlocked("shell")).containsEntry("reason", "empty-command");
    }

    @Test
    void blockWorkdirOutsideAllowedRoots() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Path outside = Files.createDirectories(tempDir.resolve("outside"));
        ShellSandbox sandbox = sandbox(outside, enabled(List.of(root.toString()), List.of("echo")));

        String result = sandbox.checkAndAudit("echo hello");

        assertThat(result).contains("Arbeitsverzeichnis liegt ausserhalb der erlaubten Wurzeln.");
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit).recordBestEffort(eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), org.mockito.ArgumentMatchers.contains("outside"),
                metadata.capture());
        assertThat(metadata.getValue()).containsEntry("reason", "workdir-outside-roots");
    }

    @Test
    void blockWorkdirTraversalOutsideAllowedRoots() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Files.createDirectories(tempDir.resolve("outside"));
        Path traversal = root.resolve("..").resolve("outside");
        ShellSandbox sandbox = sandbox(traversal, enabled(List.of(root.toString()), List.of("echo")));

        String result = sandbox.checkAndAudit("echo hello");

        assertThat(result).contains("Arbeitsverzeichnis liegt ausserhalb der erlaubten Wurzeln.");
    }

    @Test
    void blockWorkdirSymlinkOutsideAllowedRoots() throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("root"));
        Path outside = Files.createDirectories(tempDir.resolve("outside"));
        Path link = root.resolve("link");
        boolean linked;
        try {
            Files.createSymbolicLink(link, outside);
            linked = true;
        } catch (IOException | UnsupportedOperationException e) {
            linked = false;
        }
        Assumptions.assumeTrue(linked, "Symbolische Links sind auf diesem System nicht verfuegbar.");

        ShellSandbox sandbox = sandbox(link, enabled(List.of(root.toString()), List.of("echo")));

        assertThat(sandbox.checkAndAudit("echo hello"))
                .contains("Arbeitsverzeichnis liegt ausserhalb der erlaubten Wurzeln.");
    }

    @Test
    void blockUnavailableWorkdirOrRoot() throws IOException {
        Path missing = tempDir.resolve("missing");
        ShellSandbox missingWorkdir = sandbox(missing, enabled(List.of(), List.of("echo")));

        assertThat(missingWorkdir.checkAndAudit("echo hello"))
                .contains("Arbeitsverzeichnis oder erlaubte Wurzel ist nicht verfuegbar.");

        Path work = workdirInside(tempDir);
        ShellSandbox missingRoot = sandbox(work, enabled(List.of(tempDir.resolve("missing-root").toString()),
                List.of("echo")));
        assertThat(missingRoot.checkAndAudit("echo hello"))
                .contains("Arbeitsverzeichnis oder erlaubte Wurzel ist nicht verfuegbar.");

        Path file = Files.writeString(tempDir.resolve("file.txt"), "x");
        ShellSandbox fileAsRoot = sandbox(work, enabled(List.of(file.toString()), List.of("echo")));
        assertThat(fileAsRoot.checkAndAudit("echo hello"))
                .contains("Arbeitsverzeichnis oder erlaubte Wurzel ist nicht verfuegbar.");
        ShellSandbox fileAsWorkdir = sandbox(file, enabled(List.of(), List.of("echo")));
        assertThat(fileAsWorkdir.checkAndAudit("echo hello"))
                .contains("Arbeitsverzeichnis oder erlaubte Wurzel ist nicht verfuegbar.");
        verify(audit, org.mockito.Mockito.atLeast(4)).recordBestEffort(
                eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    void blockPathArgumentsOutsideWorkdir() throws IOException {
        Path work = workdirInside(tempDir);
        Files.writeString(tempDir.resolve("secret.txt"), "secret");
        ShellSandbox sandbox = sandbox(work, enabled(List.of(work.toString()), List.of("cat")));

        for (String command : List.of(
                "cat ../secret.txt",
                "cat " + tempDir.resolve("secret.txt"),
                "cat --file=../secret.txt",
                "cat ~/secret.txt")) {
            assertThat(sandbox.checkAndAudit(command))
                    .as("Pfad muss blockiert sein: %s", command)
                    .contains("Pfad liegt ausserhalb der erlaubten Wurzeln.");
        }
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit, org.mockito.Mockito.atLeastOnce()).recordBestEffort(
                eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), org.mockito.ArgumentMatchers.anyString(),
                metadata.capture());
        assertThat(metadata.getAllValues())
                .allSatisfy(values -> assertThat(values).containsEntry("reason", "path-outside-roots"));
    }

    @Test
    void allowPathArgumentsInsideWorkdirAndNonPathOptions() throws IOException {
        Path work = workdirInside(tempDir);
        Files.writeString(work.resolve("file.txt"), "x");
        ShellSandbox sandbox = sandbox(work, enabled(List.of(work.toString()), List.of("cat", "tool")));

        assertThat(sandbox.checkAndAudit("cat file.txt")).isNull();
        assertThat(sandbox.checkAndAudit("cat sub/file.txt")).isNull();
        assertThat(sandbox.checkAndAudit("cat ./file.txt")).isNull();
        assertThat(sandbox.checkAndAudit("tool --model=qwen3:8b")).isNull();
        assertThat(sandbox.checkAndAudit("tool --url=https://example.com/path")).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void blockSymlinkArgumentOutsideWorkdir() throws IOException {
        Path work = workdirInside(tempDir);
        Path outsideDir = Files.createDirectories(tempDir.resolve("outside"));
        Files.writeString(outsideDir.resolve("secret.txt"), "secret");
        Path link = work.resolve("link");
        boolean linked;
        try {
            Files.createSymbolicLink(link, outsideDir);
            linked = true;
        } catch (IOException | UnsupportedOperationException e) {
            linked = false;
        }
        Assumptions.assumeTrue(linked, "Symbolische Links sind auf diesem System nicht verfuegbar.");

        ShellSandbox sandbox = sandbox(work, enabled(List.of(work.toString()), List.of("cat")));

        assertThat(sandbox.checkAndAudit("cat link/secret.txt"))
                .contains("Pfad liegt ausserhalb der erlaubten Wurzeln.");
        assertThat(sandbox.checkAndAudit("cat link")).contains("Pfad liegt ausserhalb der erlaubten Wurzeln.");
    }

    @Test
    void blockProgramPathOutsideWorkdirEvenWhenAllowlisted() throws IOException {
        Path work = workdirInside(tempDir);
        Files.writeString(tempDir.resolve("script.sh"), "echo hi");
        ShellSandbox sandbox = sandbox(work,
                enabled(List.of(work.toString()), List.of("../script.sh", "./ok.sh")));
        Files.writeString(work.resolve("ok.sh"), "echo hi");

        assertThat(sandbox.checkAndAudit("../script.sh")).contains("Pfad liegt ausserhalb der erlaubten Wurzeln.");
        assertThat(sandbox.checkAndAudit("./ok.sh")).isNull();
    }

    @Test
    void auditReferenceIsRedactedAndTruncated() throws IOException {
        CredentialLeakGuard leakGuard = new CredentialLeakGuard(
                new GuardrailProperties(true, List.of("TOPSECRET"), List.of()), null);
        ShellSandbox sandbox = new ShellSandbox(enabled(List.of(tempDir.toString()), List.of("git")),
                workdirInside(tempDir), audit, leakGuard);
        String command = "TOPSECRET-" + "a".repeat(200);

        String result = sandbox.checkAndAudit(command);

        assertThat(result).contains("Befehl ist nicht in der Allowlist erlaubt.");
        ArgumentCaptor<String> reference = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit).recordBestEffort(eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), reference.capture(), metadata.capture());
        assertThat(reference.getValue())
                .startsWith("[REDACTED]-")
                .doesNotContain("TOPSECRET")
                .hasSizeLessThanOrEqualTo(ShellSandbox.MAX_REFERENCE_LENGTH);
        assertThat(metadata.getValue().values()).noneMatch(value -> value.contains("TOPSECRET"));
    }

    @Test
    void auditUsesActiveCallerActor() throws IOException {
        ShellSandbox sandbox = sandbox(workdirInside(tempDir), enabled(List.of(tempDir.toString()), List.of("git")));
        CallerContext caller = new CallerContext("token:k1", null, true, true, null);

        try (CallerContextHolder.Scope _ = CallerContextHolder.activate(caller)) {
            sandbox.checkAndAudit("echo hello");
        }

        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit).recordBestEffort(eq(AuditEventTypes.SANDBOX_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq("token:k1"), isNull(), eq("echo"), metadata.capture());
        assertThat(metadata.getValue()).containsEntry("component", "shell");
    }

    @Test
    void blockedCallWorksWithoutAuditService() throws IOException {
        ShellSandbox sandbox = new ShellSandbox(enabled(List.of(tempDir.toString()), List.of("git")),
                workdirInside(tempDir), null, null);

        assertThat(sandbox.checkAndAudit("echo hello"))
                .isEqualTo("Fehler: Sandbox blockiert: Befehl ist nicht in der Allowlist erlaubt.");
    }
}
