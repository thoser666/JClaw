package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.CronJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class H2CronJobStoreTest {

    @Autowired
    private H2CronJobStore store;

    @Test
    void saveAndFindPreservesCallerContext() {
        Instant now = Instant.now();
        CallerContext caller = new CallerContext("token:k1", Set.of("readFile"), false, false, Set.of("ch-1"));
        CronJob job = new CronJob("cj-caller", "Job", "0 */6 * * *", "Prompt", "ctx-1",
                true, null, now.plusSeconds(3600), now, caller);

        store.save(job);

        CronJob found = store.findById("cj-caller").orElseThrow();
        assertThat(found.caller()).isEqualTo(caller);
    }

    @Test
    void legacyJobWithoutCallerStaysNull() {
        Instant now = Instant.now();
        CronJob job = new CronJob("cj-legacy", "Job", "0 */6 * * *", "Prompt", null,
                true, null, now.plusSeconds(3600), now);

        store.save(job);

        assertThat(store.findById("cj-legacy").orElseThrow().caller()).isNull();
    }
}
