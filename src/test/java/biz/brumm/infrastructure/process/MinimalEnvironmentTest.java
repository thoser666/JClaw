package biz.brumm.infrastructure.process;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MinimalEnvironmentTest {

    @Test
    void unixEnvironmentDropsHostSecretsAndKeepsOnlyPathAndTemp() {
        Map<String, String> host = new HashMap<>();
        host.put("PATH", "/home/secret-user/bin:/opt/custom");
        host.put("HOME", "/home/secret-user");
        host.put("OPENAI_API_KEY", "sk-secret");
        host.put("GITHUB_TOKEN", "ghp-secret");
        host.put("AWS_SECRET_ACCESS_KEY", "aws-secret");
        host.put("HTTP_PROXY", "http://user:pass@proxy:3128");

        Map<String, String> env = MinimalEnvironment.create(host, "Linux", "/tmp/jclaw");

        assertThat(env)
                .containsEntry("PATH", MinimalEnvironment.UNIX_PATH)
                .containsEntry("TMPDIR", "/tmp/jclaw")
                .doesNotContainKeys("HOME", "OPENAI_API_KEY", "GITHUB_TOKEN", "AWS_SECRET_ACCESS_KEY", "HTTP_PROXY")
                .hasSize(2);
        assertThat(env.values())
                .doesNotContain("sk-secret", "ghp-secret", "aws-secret", "http://user:pass@proxy:3128");
    }

    @Test
    void macOsIsTreatedLikeUnix() {
        Map<String, String> env = MinimalEnvironment.create(Map.of("HOME", "/Users/secret"), "Mac OS X", "/var/tmp");

        assertThat(env)
                .containsOnlyKeys("PATH", "TMPDIR")
                .doesNotContainValue("/Users/secret");
    }

    @Test
    void windowsEnvironmentKeepsOnlySystemVariables() {
        Map<String, String> host = new HashMap<>();
        host.put("SystemRoot", "D:\\WinNT");
        host.put("USERPROFILE", "C:\\Users\\secret");
        host.put("APPDATA", "C:\\Users\\secret\\AppData\\Roaming");
        host.put("GITHUB_TOKEN", "ghp-secret");
        host.put("OPENAI_API_KEY", "sk-secret");
        host.put("PATH", "C:\\Tools;C:\\Secret");

        Map<String, String> env = MinimalEnvironment.create(host, "Windows 11", "C:\\Temp\\jclaw");

        assertThat(env)
                .containsEntry("SystemRoot", "D:\\WinNT")
                .containsEntry("SystemDrive", "D:")
                .containsEntry("COMSPEC", "D:\\WinNT\\System32\\cmd.exe")
                .containsEntry("PATH", "D:\\WinNT\\System32;D:\\WinNT")
                .containsEntry("PATHEXT", MinimalEnvironment.WINDOWS_PATH_EXTENSIONS)
                .containsEntry("TEMP", "C:\\Temp\\jclaw")
                .containsEntry("TMP", "C:\\Temp\\jclaw")
                .doesNotContainKeys("USERPROFILE", "APPDATA", "GITHUB_TOKEN", "OPENAI_API_KEY")
                .hasSize(7);
        assertThat(env.values()).doesNotContain("ghp-secret", "sk-secret", "C:\\Tools;C:\\Secret");
    }

    @Test
    void windowsEnvironmentFallsBackToDefaultSystemRoot() {
        Map<String, String> env = MinimalEnvironment.create(Map.of("GITHUB_TOKEN", "secret"), "Windows 10", "");

        assertThat(env)
                .containsEntry("SystemRoot", MinimalEnvironment.WINDOWS_SYSTEM_ROOT_DEFAULT)
                .containsEntry("SystemDrive", "C:")
                .doesNotContainKey("TEMP")
                .doesNotContainKey("TMP")
                .doesNotContainKey("GITHUB_TOKEN");
    }

    @Test
    void allowlistCopiesListedHostVariablesAndOverridesBasePath() {
        Map<String, String> host = new HashMap<>();
        host.put("PATH", "/home/secret-user/bin:/opt/custom");
        host.put("MY_TOOL_HOME", "/opt/my-tool");
        host.put("HOME", "/home/secret-user");
        host.put("GITHUB_TOKEN", "ghp-secret");

        Map<String, String> env = MinimalEnvironment.create(host, "Linux", "/tmp/jclaw",
                List.of("PATH", "MY_TOOL_HOME", "MISSING", " "));

        assertThat(env)
                .containsEntry("PATH", "/home/secret-user/bin:/opt/custom")
                .containsEntry("MY_TOOL_HOME", "/opt/my-tool")
                .containsEntry("TMPDIR", "/tmp/jclaw")
                .doesNotContainKeys("MISSING", "HOME", "GITHUB_TOKEN")
                .hasSize(3);
    }

    @Test
    void nullAllowlistAndNullHostValueAreIgnored() {
        Map<String, String> host = new HashMap<>();
        host.put("PATH", "/custom/bin");
        host.put("NULL_VAR", null);

        Map<String, String> minimal = MinimalEnvironment.create(host, "Linux", "/tmp/jclaw", null);
        Map<String, String> withNullValue = MinimalEnvironment.create(host, "Linux", "/tmp/jclaw", List.of("NULL_VAR"));

        assertThat(minimal)
                .containsOnlyKeys("PATH", "TMPDIR")
                .containsEntry("PATH", MinimalEnvironment.UNIX_PATH);
        assertThat(withNullValue).doesNotContainKey("NULL_VAR");
    }

    @Test
    void windowsAllowlistMatchesNamesCaseInsensitively() {
        Map<String, String> host = new HashMap<>();
        host.put("Path", "C:\\Tools;C:\\Secret");
        host.put("My_Tool", "C:\\MyTool");
        host.put("USERPROFILE", "C:\\Users\\secret");

        Map<String, String> env = MinimalEnvironment.create(host, "Windows 11", "C:\\Temp\\jclaw",
                List.of("PATH", "my_tool"));

        assertThat(env)
                .containsEntry("PATH", "C:\\Tools;C:\\Secret")
                .containsEntry("My_Tool", "C:\\MyTool")
                .doesNotContainKeys("Path", "USERPROFILE")
                .hasSize(8);
    }

    @Test
    void applyToReplacesInheritedProcessBuilderEnvironment() {
        ProcessBuilder processBuilder = new ProcessBuilder("echo");
        processBuilder.environment().put("JCLAW_HOST_SECRET", "leak");

        MinimalEnvironment.applyTo(processBuilder);

        assertThat(processBuilder.environment())
                .doesNotContainKey("JCLAW_HOST_SECRET")
                .isEqualTo(MinimalEnvironment.create());
    }

    @Test
    void applyToWithAllowlistCopiesAllowedHostVariableOnly() {
        ProcessBuilder processBuilder = new ProcessBuilder("echo");
        processBuilder.environment().put("JCLAW_HOST_SECRET", "leak");

        MinimalEnvironment.applyTo(processBuilder, List.of("PATH", "JCLAW_HOST_SECRET"));

        assertThat(processBuilder.environment())
                .containsEntry("PATH", System.getenv("PATH"))
                .doesNotContainKey("JCLAW_HOST_SECRET");
    }
}
