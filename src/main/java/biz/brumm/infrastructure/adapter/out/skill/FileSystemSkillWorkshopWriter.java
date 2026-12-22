package biz.brumm.infrastructure.adapter.out.skill;

import biz.brumm.config.SkillProperties;
import biz.brumm.domain.model.Skill;
import biz.brumm.domain.port.out.SkillWorkshopWriter;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Dateisystem-Writer für den Skill-Workshop. Schreibt Skills als
 * {@code <skills.dir>/<name>/SKILL.md} (AgentSkills-Format, kompatibel zu
 * {@link FileSystemSkillProvider}). Die {@code targetHash}-Bindung läuft über die rohen
 * {@code SKILL.md}-Bytes, damit externe Änderungen vor {@code apply} als stale erkannt werden.
 */
@Component
public class FileSystemSkillWorkshopWriter implements SkillWorkshopWriter {

    private static final List<String> SKILL_FILENAMES = List.of("SKILL.md", "skill.md");
    private static final String FRONTMATTER_DELIMITER = "---";
    private static final String SHA_256 = "SHA-256";

    private final Path skillsDir;

    public FileSystemSkillWorkshopWriter(SkillProperties properties) {
        this.skillsDir = Path.of(properties.dir()).toAbsolutePath().normalize();
    }

    @Override
    public boolean exists(String name) {
        return skillFile(name) != null;
    }

    @Override
    public String contentHash(String name) {
        Path file = skillFile(name);
        if (file == null) {
            return "";
        }
        try {
            return sha256Hex(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new IllegalStateException("SKILL.md konnte nicht gelesen werden: " + file, e);
        }
    }

    @Override
    public Skill write(Skill skill) {
        try {
            Path base = canonicalSkillsDir(true);
            Path dir = resolveSkillDir(base, skill.name());
            Files.createDirectories(dir);
            Path realDir = dir.toRealPath();
            if (!realDir.startsWith(base) || realDir.equals(base)) {
                throw new IllegalArgumentException("Ungültiger Skill-Name: " + skill.name());
            }
            Path file = realDir.resolve("SKILL.md").normalize();
            if (!file.startsWith(base)) {
                throw new IllegalArgumentException("Ungültiger Skill-Name: " + skill.name());
            }
            Files.writeString(file, serialize(skill), StandardCharsets.UTF_8);
            return new Skill(skill.name(), skill.description(), skill.content(), realDir.toString());
        } catch (IOException e) {
            throw new IllegalStateException("Skill konnte nicht geschrieben werden: " + skill.name(), e);
        }
    }

    private Path skillFile(String name) {
        validateSkillName(name);
        try {
            Path base = canonicalSkillsDir(false);
            Path dir = resolveSkillDir(base, name);
            if (!Files.isDirectory(dir)) {
                return null;
            }
            for (String filename : SKILL_FILENAMES) {
                Path file = dir.resolve(filename).normalize();
                if (!file.startsWith(base) || !Files.isRegularFile(file)) {
                    continue;
                }
                Path realFile = file.toRealPath();
                if (!realFile.startsWith(base)) {
                    throw new IllegalArgumentException("Ungültiger Skill-Name: " + name);
                }
                return realFile;
            }
        } catch (IOException e) {
            return null;
        }
        return null;
    }

    private Path canonicalSkillsDir(boolean create) throws IOException {
        Path base = skillsDir.toAbsolutePath().normalize();
        if (create) {
            Files.createDirectories(base);
        }
        return base.toRealPath();
    }

    private static void validateSkillName(String name) {
        if (name == null || name.isBlank() || name.equals(".") || name.equals("..")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Ungültiger Skill-Name: " + name);
        }
    }

    private static Path resolveSkillDir(Path canonicalBase, String name) {
        validateSkillName(name);
        Path dir = canonicalBase.resolve(name).normalize();
        if (dir.equals(canonicalBase) || !dir.startsWith(canonicalBase)) {
            throw new IllegalArgumentException("Ungültiger Skill-Name: " + name);
        }
        return dir;
    }

    private String serialize(Skill skill) {
        String description = skill.description().replaceAll("\\R+", " ").strip();
        return FRONTMATTER_DELIMITER + System.lineSeparator()
                + "name: " + skill.name() + System.lineSeparator()
                + "description: " + description + System.lineSeparator()
                + FRONTMATTER_DELIMITER + System.lineSeparator()
                + System.lineSeparator()
                + skill.content().strip() + System.lineSeparator();
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance(SHA_256);
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 nicht verfügbar", e);
        }
    }
}