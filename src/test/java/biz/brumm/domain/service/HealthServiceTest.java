package biz.brumm.domain.service;

import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.model.HealthReport;
import biz.brumm.domain.port.out.HealthCheckPort;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HealthServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-13T10:00:00Z");

    private final MutableClock clock = new MutableClock(T0);

    @Test
    void allHealthyChecksMakeTheReportReady() {
        HealthService service = service(
                new CountingCheck("database", HealthCheck.up("database", "ok")),
                new CountingCheck("model", HealthCheck.up("model", "ok")));

        HealthReport report = service.readiness();

        assertThat(report.ready()).isTrue();
        assertThat(report.checkedAt()).isEqualTo(T0);
        assertThat(report.checks()).extracting(HealthCheck::component).containsExactly("database", "model");
    }

    @Test
    void oneUnhealthyCheckMakesTheReportNotReadyAndKeepsTheDetail() {
        HealthService service = service(
                new CountingCheck("database", HealthCheck.up("database", "ok")),
                new CountingCheck("model", HealthCheck.down("model", "Modell fehlt")));

        HealthReport report = service.readiness();

        assertThat(report.ready()).isFalse();
        assertThat(report.checks()).extracting(HealthCheck::detail)
                .containsExactly("ok", "Modell fehlt");
    }

    @Test
    void exceptionInACheckBecomesAnUnhealthyEntry() {
        CountingCheck broken = new CountingCheck("database", HealthCheck.up("database", "ok"));
        broken.failWith(new IllegalStateException("Verbindung verloren"));

        HealthReport report = service(broken).readiness();

        assertThat(report.ready()).isFalse();
        assertThat(report.checks().getFirst().component()).isEqualTo("database");
        assertThat(report.checks().getFirst().detail()).isEqualTo("Pruefung fehlgeschlagen: Verbindung verloren");
    }

    @Test
    void secondCallWithinTheCacheTtlDoesNotProbeAgain() {
        CountingCheck database = new CountingCheck("database", HealthCheck.up("database", "ok"));
        HealthService service = service(database);

        service.readiness();
        clock.advance(HealthService.CACHE_TTL.minusSeconds(1));
        HealthReport cached = service.readiness();

        assertThat(database.calls).isEqualTo(1);
        assertThat(cached.checkedAt()).isEqualTo(T0);
    }

    @Test
    void probeRunsAgainAfterTheCacheTtl() {
        CountingCheck database = new CountingCheck("database", HealthCheck.up("database", "ok"));
        HealthService service = service(database);

        service.readiness();
        clock.advance(HealthService.CACHE_TTL);
        HealthReport fresh = service.readiness();

        assertThat(database.calls).isEqualTo(2);
        assertThat(fresh.checkedAt()).isEqualTo(T0.plus(HealthService.CACHE_TTL));
    }

    private HealthService service(HealthCheckPort... ports) {
        return new HealthService(List.of(ports), clock);
    }

    private static final class CountingCheck implements HealthCheckPort {

        private final String component;
        private final HealthCheck result;
        private int calls;
        private RuntimeException failure;

        private CountingCheck(String component, HealthCheck result) {
            this.component = component;
            this.result = result;
        }

        private void failWith(RuntimeException failure) {
            this.failure = failure;
        }

        @Override
        public String component() {
            return component;
        }

        @Override
        public HealthCheck check() {
            calls++;
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
