package biz.brumm.domain.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class BackupServiceTest {

    @TempDir
    Path sourceDir;

    @TempDir
    Path backupDir;

    @Test
    void createBackupZipsSourceFiles() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        Files.createDirectories(sourceDir.resolve("sub"));
        Files.writeString(sourceDir.resolve("sub/b.txt"), "world");

        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();

        assertThat(Files.exists(archive)).isTrue();
        assertThat(archive.getFileName().toString()).startsWith("backup-").endsWith(".zip");
        assertThat(service.verifyBackup(archive)).isTrue();
        assertThat(service.listBackups()).hasSize(1);
    }

    @Test
    void listBackupsEmptyWhenNoDir() throws Exception {
        Path emptyBackup = backupDir.resolve("none");
        BackupService service = new BackupService(sourceDir, emptyBackup);
        assertThat(service.listBackups()).isEmpty();
    }

    @Test
    void verifyBackupFalseForMissingFile() {
        BackupService service = new BackupService(sourceDir, backupDir);
        assertThat(service.verifyBackup(null)).isFalse();
        assertThat(service.verifyBackup(backupDir.resolve("gibt-es-nicht.zip"))).isFalse();
    }

    @Test
    void verifyBackupAcceptsRelativeArchiveName() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();

        assertThat(service.verifyBackup(Path.of(archive.getFileName().toString()))).isTrue();
    }

    @Test
    void restoreBackupRejectsNullInputs() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();

        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> service.restoreBackup(null, sourceDir.resolve("target")));
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> service.restoreBackup(archive, null));
    }

    @Test
    void restoreBackupCreatesNestedRelativeTargetAndDirectoryEntries() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();
        Path updated = backupDir.resolve("with-dir.zip");
        try (var zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(updated))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("sub/"));
            zos.closeEntry();
            zos.putNextEntry(new java.util.zip.ZipEntry("sub/b.txt"));
            zos.write("world".getBytes());
            zos.closeEntry();
        }
        assertThat(service.verifyBackup(archive)).isTrue();
        assertThat(service.verifyBackup(updated)).isTrue();

        service.restoreBackup(updated, Path.of("nested/target"));

        assertThat(sourceDir.resolve("nested/target/sub/b.txt")).hasContent("world");
    }

    @Test
    void restoreBackupExtractsFiles() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();

        Path target = sourceDir.resolve("restored");
        service.restoreBackup(archive, target);

        assertThat(Files.readString(target.resolve("a.txt"))).isEqualTo("hello");
    }

    @Test
    void restoreRejectsPathTraversal() throws Exception {
        // Manuell ein Archiv mit traversal entry erstellen
        Path evil = backupDir.resolve("evil.zip");
        try (var zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(evil))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("../escape.txt"));
            zos.write("x".getBytes());
            zos.closeEntry();
        }
        BackupService service = new BackupService(sourceDir, backupDir);
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> service.restoreBackup(evil, sourceDir.resolve("target")));
    }

    @Test
    void verifyBackupRejectsArchiveOutsideBackupDir() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();
        Path outside = sourceDir.resolve("fremd.zip");
        Files.copy(archive, outside);

        assertThat(service.verifyBackup(outside)).isFalse();
        assertThat(service.verifyBackup(archive)).isTrue();
    }

    @Test
    void restoreBackupRejectsArchiveOutsideBackupDir() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();
        Path outside = sourceDir.resolve("fremd.zip");
        Files.copy(archive, outside);

        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> service.restoreBackup(outside, sourceDir.resolve("target")));
    }

    @Test
    void restoreBackupRejectsTargetOutsideSourceDir() throws Exception {
        Files.writeString(sourceDir.resolve("a.txt"), "hello");
        BackupService service = new BackupService(sourceDir, backupDir);
        Path archive = service.createBackup();

        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> service.restoreBackup(archive, backupDir.resolve("restored")));
    }
}