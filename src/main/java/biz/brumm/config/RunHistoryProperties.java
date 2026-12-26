package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Konfiguration der Run-History (P4-27): Trajektorien mit Speicherbudget und Archiv.
 *
 * @param maxBytes      Speicherbudget fuer gespeicherte Trajektorien in Bytes; {@code 0} = unbegrenzt
 * @param retentionDays Aufbewahrung abgeschlossener Trajektorien in Tagen; {@code 0} = unbegrenzt
 * @param archiveDir    Zielverzeichnis fuer archivierte Trajektorien (JSON-Dateien je Lauf)
 */
@ConfigurationProperties(prefix = "jclaw.run-history")
public record RunHistoryProperties(long maxBytes, int retentionDays, String archiveDir) {

    public static final long DEFAULT_MAX_BYTES = 10L * 1024L * 1024L;
    public static final int DEFAULT_RETENTION_DAYS = 30;
    public static final String DEFAULT_ARCHIVE_DIR = "./run-history-archive";

    public RunHistoryProperties {
        if (maxBytes < 0) {
            maxBytes = 0;
        }
        if (retentionDays < 0) {
            retentionDays = 0;
        }
        if (archiveDir == null || archiveDir.isBlank()) {
            archiveDir = DEFAULT_ARCHIVE_DIR;
        }
    }
}
