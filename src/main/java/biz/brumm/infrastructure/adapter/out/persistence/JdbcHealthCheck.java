package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.port.out.HealthCheckPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/**
 * Datenbank-Pruefung fuer den Readiness-Endpoint: eine echte Abfrage auf der
 * konfigurierten Datenquelle. Eigene {@link JdbcTemplate}-Instanz mit kurzem Zeitlimit,
 * damit ein haengender Pool den Endpoint nicht blockiert.
 */
@Component
public class JdbcHealthCheck implements HealthCheckPort {

    private static final int QUERY_TIMEOUT_SECONDS = 2;

    private final JdbcTemplate jdbcTemplate;

    public JdbcHealthCheck(DataSource dataSource) {
        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.jdbcTemplate.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
    }

    @Override
    public String component() {
        return "database";
    }

    @Override
    public HealthCheck check() {
        Integer result = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        if (result == null || result != 1) {
            return HealthCheck.down(component(), "SELECT 1 lieferte kein Ergebnis");
        }
        return HealthCheck.up(component(), "Abfrage erfolgreich");
    }
}
