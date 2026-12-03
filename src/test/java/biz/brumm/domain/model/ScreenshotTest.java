package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScreenshotTest {

    @Test
    void defaultsAndValues() {
        Instant now = Instant.now();
        Screenshot shot = new Screenshot("sh1", "s1",
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
                1920, 1080, "png", now);
        assertThat(shot.id()).isEqualTo("sh1");
        assertThat(shot.sessionId()).isEqualTo("s1");
        assertThat(shot.imageData()).startsWith("iVBORw0KGgo");
        assertThat(shot.width()).isEqualTo(1920);
        assertThat(shot.height()).isEqualTo(1080);
        assertThat(shot.format()).isEqualTo("png");
        assertThat(shot.capturedAt()).isEqualTo(now);
    }

    @Test
    void isBase64ReturnsTrueForValidBase64() {
        Screenshot shot = new Screenshot("sh1", "s1",
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
                10, 10, "png", Instant.now());
        assertThat(shot.isBase64()).isTrue();
    }

    @Test
    void isBase64ReturnsFalseForNonBase64() {
        Screenshot shot = new Screenshot("sh1", "s1",
                "not base64!!!data", 10, 10, "png", Instant.now());
        assertThat(shot.isBase64()).isFalse();
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class,
                () -> new Screenshot("", "s1", "data", 10, 10, "png", Instant.now()));
        assertThrows(IllegalArgumentException.class,
                () -> new Screenshot("sh1", "", "data", 10, 10, "png", Instant.now()));
        assertThrows(IllegalArgumentException.class,
                () -> new Screenshot("sh1", "s1", "", 10, 10, "png", Instant.now()));
        assertThrows(IllegalArgumentException.class,
                () -> new Screenshot("sh1", "s1", "data", 0, 10, "png", Instant.now()));
        assertThrows(IllegalArgumentException.class,
                () -> new Screenshot("sh1", "s1", "data", 10, -5, "png", Instant.now()));
    }
}
