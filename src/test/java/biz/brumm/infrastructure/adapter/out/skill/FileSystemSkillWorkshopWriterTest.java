package biz.brumm.infrastructure.adapter.out.skill;

import biz.brumm.config.SkillProperties;
import biz.brumm.domain.model.Skill;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileSystemSkillWorkshopWriterTest {

    @TempDir
    Path tempDir;

    private FileSystemSkillWorkshopWriter writer() {
        return new FileSystemSkillWorkshopWriter(new SkillProperties(tempDir.toString(), List.of()));
    }

    @Test
    void writeCreatesSkillProviderReadableSkill() {
        writer().write(new Skill("morning-catchup", "Morgen-Routine", "Tue montags die Inbox.", null));

        FileSystemSkillProvider provider = new FileSystemSkillProvider(
                new SkillProperties(tempDir.toString(), List.of()));
        List<Skill> skills = provider.findAll();

        assertThat(skills).hasSize(1);
        assertThat(skills.get(0).name()).isEqualTo("morning-catchup");
        assertThat(skills.get(0).description()).isEqualTo("Morgen-Routine");
        assertThat(skills.get(0).content()).contains("Tue montags die Inbox.");
    }

    @Test
    void existsReflectsWrittenSkill() {
        FileSystemSkillWorkshopWriter writer = writer();
        assertThat(writer.exists("morning-catchup")).isFalse();

        writer.write(new Skill("morning-catchup", "A", "Body", null));

        assertThat(writer.exists("morning-catchup")).isTrue();
        assertThat(writer.contentHash("morning-catchup")).isNotEmpty();
    }

    @Test
    void contentHashChangesWhenExternalEditChangesTheFile() throws IOException {
        FileSystemSkillWorkshopWriter writer = writer();
        writer.write(new Skill("qa-check", "QA", "alt", null));
        String before = writer.contentHash("qa-check");

        Path file = tempDir.resolve("qa-check").resolve("SKILL.md");
        String edited = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("alt", "neu");
        Files.writeString(file, edited, StandardCharsets.UTF_8);

        assertThat(writer.contentHash("qa-check")).isNotEqualTo(before);
    }

    @Test
    void contentHashIsEmptyForMissingSkill() {
        assertThat(writer().contentHash("nicht-da")).isEmpty();
        FileSystemSkillWorkshopWriter noDir = new FileSystemSkillWorkshopWriter(
                new SkillProperties(tempDir.resolve("missing").toString(), List.of()));
        assertThat(noDir.exists("nicht-da")).isFalse();
        assertThat(noDir.contentHash("nicht-da")).isEmpty();
    }

    @Test
    void writeWrapsFilesystemErrorsAsIllegalState() throws IOException {
        Path blocked = tempDir.resolve("blocked");
        Files.writeString(blocked, "Datei statt Verzeichnis");
        FileSystemSkillWorkshopWriter writer = new FileSystemSkillWorkshopWriter(
                new SkillProperties(blocked.toString(), List.of()));

        assertThatThrownBy(() -> writer.write(new Skill("qa-check", "QA", "Body", null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void emptySkillDirectoryIsReportedAsMissing() throws IOException {
        Files.createDirectories(tempDir.resolve("empty-skill"));

        assertThat(writer().exists("empty-skill")).isFalse();
    }

    @Test
    void rejectsSkillNamesWithPathTraversal() {
        FileSystemSkillWorkshopWriter writer = writer();

        assertThatThrownBy(() -> writer.write(new Skill("../evil", "A", "Body", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> writer.exists("../evil"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> writer.contentHash("../evil"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(tempDir.resolve("evil")).doesNotExist();
    }

    @Test
    void writeMaterializesFrontmatterAndSingleLineDescription() throws IOException {
        writer().write(new Skill("qa-check", "Zeile eins\nZeile zwei", "Body", null));

        String content = Files.readString(tempDir.resolve("qa-check").resolve("SKILL.md"), StandardCharsets.UTF_8);

        assertThat(content).startsWith("---");
        assertThat(content).contains("name: qa-check");
        assertThat(content).contains("description: Zeile eins Zeile zwei");
        assertThat(content).endsWith("Body" + System.lineSeparator());
    }
}