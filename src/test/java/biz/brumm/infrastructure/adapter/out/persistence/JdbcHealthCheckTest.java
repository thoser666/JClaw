package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.HealthCheck;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcHealthCheckTest {

    @Test
    void reportsTheDatabaseAsHealthyWhenTheQuerySucceeds() {
        JdbcHealthCheck check = new JdbcHealthCheck(h2DataSource());

        HealthCheck result = check.check();

        assertThat(result.component()).isEqualTo("database");
        assertThat(result.healthy()).isTrue();
        assertThat(result.detail()).isEqualTo("Abfrage erfolgreich");
    }

    @Test
    void letsTheAccessExceptionThroughSoTheServiceCanReportIt() {
        JdbcDataSource unreachable = new JdbcDataSource();
        unreachable.setURL("jdbc:h2:tcp://127.0.0.1:1/does-not-exist");
        unreachable.setUser("sa");
        JdbcHealthCheck check = new JdbcHealthCheck(unreachable);

        assertThatThrownBy(check::check).isInstanceOf(DataAccessException.class);
    }

    private static JdbcDataSource h2DataSource() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:health-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        return dataSource;
    }
}
