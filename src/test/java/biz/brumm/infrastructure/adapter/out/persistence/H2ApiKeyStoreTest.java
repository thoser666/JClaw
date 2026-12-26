package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.ApiKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class H2ApiKeyStoreTest {

    @Autowired
    private H2ApiKeyStore store;

    @Test
    void saveAndFindPreservesRole() {
        ApiKey key = new ApiKey("key-role", "Bot", "hash-role", Instant.now(), "restricted");

        store.save(key);

        ApiKey found = store.findByTokenHash("hash-role").orElseThrow();
        assertThat(found.role()).isEqualTo("restricted");
    }

    @Test
    void legacyConstructorUsesSystemRole() {
        ApiKey key = new ApiKey("key-system", "Lokal", "hash-system", Instant.now());

        store.save(key);

        assertThat(store.findByTokenHash("hash-system").orElseThrow().role()).isEqualTo(ApiKey.SYSTEM_ROLE);
    }
}
