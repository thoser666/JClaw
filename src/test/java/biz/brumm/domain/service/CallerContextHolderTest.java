package biz.brumm.domain.service;

import biz.brumm.domain.model.CallerContext;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CallerContextHolderTest {

    @Test
    void activateSetsAndRestoresContext() {
        CallerContext restricted = new CallerContext("token:k1", Set.of("readFile"), false, false, Set.of("ch-1"));

        try (var _ = CallerContextHolder.activate(restricted)) {
            assertThat(CallerContextHolder.current()).isEqualTo(restricted);
            assertThat(CallerContextHolder.currentOrDefault()).isEqualTo(restricted);

            CallerContext nested = new CallerContext("token:k2", null, true, true, null);
            try (var _ = CallerContextHolder.activate(nested)) {
                assertThat(CallerContextHolder.current()).isEqualTo(nested);
            }
            assertThat(CallerContextHolder.current()).isEqualTo(restricted);
        }

        assertThat(CallerContextHolder.current()).isNull();
        assertThat(CallerContextHolder.currentOrDefault()).isEqualTo(CallerContext.system());
    }

    @Test
    void contextDoesNotLeakIntoOtherThreads() throws Exception {
        CallerContext restricted = new CallerContext("token:k1", Set.of("readFile"), false, false, null);
        AtomicReference<CallerContext> seenInOtherThread = new AtomicReference<>();

        try (var _ = CallerContextHolder.activate(restricted)) {
            CompletableFuture<Void> other = CompletableFuture.runAsync(
                    () -> seenInOtherThread.set(CallerContextHolder.current()));
            other.get(5, TimeUnit.SECONDS);
            assertThat(seenInOtherThread.get()).isNull();
        }
    }

    @Test
    void explicitActivationWorksInAnotherThread() throws Exception {
        CallerContext restricted = new CallerContext("token:k1", Set.of("readFile"), false, false, null);
        AtomicReference<CallerContext> seenInOtherThread = new AtomicReference<>();

        CompletableFuture<Void> other = CompletableFuture.runAsync(() -> {
            try (var _ = CallerContextHolder.activate(restricted)) {
                seenInOtherThread.set(CallerContextHolder.current());
            }
        });
        other.get(5, TimeUnit.SECONDS);

        assertThat(seenInOtherThread.get()).isEqualTo(restricted);
    }
}
