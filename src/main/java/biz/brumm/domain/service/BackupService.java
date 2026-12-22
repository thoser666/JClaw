package biz.brumm.domain.service;

import biz.brumm.config.BackupProperties;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Backup & Restore (P4-10): sichert ein Quellverzeichnis (Daten, Konfiguration,
 * Memory-Vault) als ZIP-Archiv und stellt es wieder her.
 *
 * <p>Keine neuen Abhängigkeiten — reines JDK ({@link java.util.zip}). Das
 * Quell- und Zielverzeichnis sind konfigurierbar ({@code jclaw.backup.source} /
 * {@code jclaw.backup.dir}), im Test direkt über den Konstruktor setzbar.</p>
 */
@Service
public class BackupService {

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    private final Path sourceDir;
    private final Path backupDir;

    public BackupService(Path sourceDir, Path backupDir) {
        this.sourceDir = sourceDir;
        this.backupDir = backupDir;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public BackupService(BackupProperties properties) {
        this(Paths.get(properties.source()), Paths.get(properties.dir()));
    }

    public Path sourceDir() {
        return sourceDir;
    }

    public Path backupDir() {
        return backupDir;
    }

    /**
     * Erstellt ein neues ZIP-Backup des Quellverzeichnisses.
     *
     * @return Pfad des erzeugten Archivs
     */
    public Path createBackup() throws IOException {
        Files.createDirectories(backupDir);
        String name = "backup-" + TS.format(Instant.now()) + ".zip";
        Path archive = backupDir.resolve(name);
        try (OutputStream fos = Files.newOutputStream(archive);
             ZipOutputStream zos = new ZipOutputStream(fos)) {
            if (Files.exists(sourceDir)) {
                try (Stream<Path> walk = Files.walk(sourceDir)) {
                    walk.filter(Files::isRegularFile).forEach(file -> {
                        String entryName = sourceDir.relativize(file).toString().replace('\\', '/');
                        try {
                            zos.putNextEntry(new ZipEntry(entryName));
                            Files.copy(file, zos);
                            zos.closeEntry();
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
                }
            }
        }
        return archive;
    }

    /**
     * Listet vorhandene Backup-Archive (neueste zuerst).
     */
    public List<BackupInfo> listBackups() throws IOException {
        List<BackupInfo> result = new ArrayList<>();
        if (!Files.exists(backupDir)) {
            return result;
        }
        try (Stream<Path> stream = Files.list(backupDir)) {
            stream.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".zip"))
                    .forEach(p -> {
                        try {
                            result.add(new BackupInfo(p.getFileName().toString(), p,
                                    Files.size(p), Files.getLastModifiedTime(p).toInstant()));
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
        }
        result.sort((a, b) -> b.createdAt().compareTo(a.createdAt()));
        return result;
    }

    /**
     * Prüft, ob ein Archiv intakt ist (alle Entries lesbar).
     */
    public boolean verifyBackup(Path archive) {
        if (archive == null) {
            return false;
        }
        try {
            Path canonicalArchive = resolveArchive(archive);
            try (ZipFile zf = new ZipFile(canonicalArchive.toFile())) {
                var entries = zf.entries();
                while (entries.hasMoreElements()) {
                    var e = entries.nextElement();
                    if (e.isDirectory()) continue;
                    // Entry-Daten lesen, um Korruption zu erkennen
                    try (var is = zf.getInputStream(e)) {
                        byte[] buf = new byte[4096];
                        while (is.read(buf) != -1) {
                            // konsumieren
                        }
                    }
                }
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Stellt ein Archiv in das Zielverzeichnis wieder her (überschreibt vorhandene Dateien).
     */
    public void restoreBackup(Path archive, Path targetDir) throws IOException {
        Path canonicalArchive = resolveArchive(archive);
        Path canonicalTarget = resolveRestoreTarget(targetDir);
        try (ZipFile zf = new ZipFile(canonicalArchive.toFile())) {
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                Path target = canonicalTarget.resolve(entry.getName()).normalize();
                if (!target.startsWith(canonicalTarget) || target.equals(canonicalTarget)) {
                    throw new IOException("Ungültiger Entry-Pfad: " + entry.getName());
                }
                Path parent = target.getParent();
                if (parent == null) {
                    throw new IOException("Ungültiger Entry-Pfad: " + entry.getName());
                }
                Files.createDirectories(parent);
                Path realParent = parent.toRealPath();
                if (!realParent.startsWith(canonicalTarget)) {
                    throw new IOException("Ungültiger Entry-Pfad: " + entry.getName());
                }
                Path realTarget = realParent.resolve(target.getFileName()).normalize();
                if (!realTarget.startsWith(canonicalTarget) || realTarget.equals(canonicalTarget)) {
                    throw new IOException("Ungültiger Entry-Pfad: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(realTarget);
                } else {
                    try (var is = zf.getInputStream(entry)) {
                        Files.copy(is, realTarget, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    private Path resolveArchive(Path archive) throws IOException {
        if (archive == null) {
            throw new IOException("Backup-Archiv fehlt.");
        }
        Path base = backupDir.toAbsolutePath().normalize();
        Files.createDirectories(base);
        Path candidate = (archive.isAbsolute() ? archive : base.resolve(archive)).normalize();
        if (!candidate.startsWith(base) || candidate.equals(base)) {
            throw new IOException("Backup-Archiv liegt außerhalb des Backup-Verzeichnisses: " + archive);
        }
        if (!Files.exists(candidate)) {
            throw new NoSuchFileException(archive.toString());
        }
        Path realBase = base.toRealPath();
        Path realArchive = candidate.toRealPath();
        if (!realArchive.startsWith(realBase) || realArchive.equals(realBase)) {
            throw new IOException("Backup-Archiv liegt außerhalb des Backup-Verzeichnisses: " + archive);
        }
        return realArchive;
    }

    private Path resolveRestoreTarget(Path targetDir) throws IOException {
        if (targetDir == null) {
            throw new IOException("Restore-Ziel fehlt.");
        }
        Path base = sourceDir.toAbsolutePath().normalize();
        Files.createDirectories(base);
        Path candidate = (targetDir.isAbsolute() ? targetDir : base.resolve(targetDir)).normalize();
        if (!candidate.startsWith(base)) {
            throw new IOException("Restore-Ziel liegt außerhalb des Quellverzeichnisses: " + targetDir);
        }
        Path existing = candidate;
        while (!existing.equals(base) && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        Path realBase = base.toRealPath();
        Path realExisting = existing.toRealPath();
        if (!realExisting.startsWith(realBase)) {
            throw new IOException("Restore-Ziel liegt außerhalb des Quellverzeichnisses: " + targetDir);
        }
        Path canonicalTarget = realExisting.resolve(existing.relativize(candidate)).normalize();
        if (!canonicalTarget.startsWith(realBase)) {
            throw new IOException("Restore-Ziel liegt außerhalb des Quellverzeichnisses: " + targetDir);
        }
        Files.createDirectories(canonicalTarget);
        Path realTarget = canonicalTarget.toRealPath();
        if (!realTarget.startsWith(realBase)) {
            throw new IOException("Restore-Ziel liegt außerhalb des Quellverzeichnisses: " + targetDir);
        }
        return realTarget;
    }

    public record BackupInfo(String name, Path path, long size, Instant createdAt) {
    }
}