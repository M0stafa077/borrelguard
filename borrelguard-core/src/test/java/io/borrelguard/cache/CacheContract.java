package io.borrelguard.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.borrelguard.QuotaManager;
import io.borrelguard.Reservation;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Rate;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import io.borrelguard.storage.model.ReserveCommand;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.support.MutableClock;
import io.borrelguard.usage.Usage;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

abstract class CacheContract {

    private final MutableClock clock = new MutableClock("2090-03-15T12:00:00Z");
    private final CountingStorage storage = new CountingStorage();
    private final String consumer = "user-" + UUID.randomUUID();
    private QuotaManager manager;

    protected abstract Cache cache();

    @BeforeEach
    void createManager() {
        manager = QuotaManager.builder().storage(storage).clock(clock).cache(cache()).build()
                .define(Resource.named("email").quota(Quota.of("emails").limit(5).perDay()).build())
                .define(Resource.named("search").rateLimit(Rate.of(1).perSecond()).build());
    }

    private void assertRefused(long items) {
        assertThatThrownBy(() -> manager.consume("email", consumer, Usage.items(items)))
                .isInstanceOf(LimitExceededException.class);
    }

    @Test
    void repeatsARefusalWithoutAskingTheStorage() {
        manager.consume("email", consumer, Usage.items(4));
        assertRefused(2);
        int before = storage.decisions;

        assertRefused(2);
        assertRefused(3);
        assertThat(storage.decisions).isEqualTo(before);

        manager.consume("email", consumer, Usage.items(1));
        assertThat(storage.decisions).isEqualTo(before + 1);
    }

    @Test
    void reportsTheSameNumbersFromTheCache() {
        manager.consume("email", consumer, Usage.items(4));
        assertRefused(2);

        assertThatThrownBy(() -> manager.consume("email", consumer, Usage.items(3)))
                .isInstanceOfSatisfying(LimitExceededException.class, refusal -> {
                    assertThat(refusal.status().used()).isEqualTo(4);
                    assertThat(refusal.requested()).isEqualTo(3);
                    assertThat(refusal.retryAfter()).contains(Duration.ofHours(12));
                });
    }

    @Test
    void asksAgainAfterUsageWasGivenBack() {
        Reservation reservation = manager.reserve("email", consumer, Usage.items(5));
        assertRefused(1);
        reservation.commit(Usage.items(4));
        manager.consume("email", consumer);

        assertRefused(1);
        manager.giveBack("email", consumer, Usage.one());
        manager.consume("email", consumer);

        Reservation other = manager.reserve("email", consumer + "2", Usage.items(5));
        assertThatThrownBy(() -> manager.consume("email", consumer + "2")).isInstanceOf(LimitExceededException.class);
        other.release();
        manager.consume("email", consumer + "2");
    }

    @Test
    void asksAgainAfterAFewSeconds() {
        manager.consume("email", consumer, Usage.items(5));
        assertRefused(1);
        int before = storage.decisions;

        clock.advance(Duration.ofSeconds(5));

        assertRefused(1);
        assertThat(storage.decisions).isEqualTo(before + 1);
    }

    @Test
    void neverRefusesLongerThanTheLimitItself() {
        manager.consume("search", consumer);
        assertThatThrownBy(() -> manager.consume("search", consumer))
                .isInstanceOfSatisfying(LimitExceededException.class,
                        refusal -> clock.advance(refusal.retryAfter().orElseThrow()));

        manager.consume("search", consumer);
    }

    @Test
    void letsAPaidRetryPass() {
        manager.consume("email", consumer, Usage.items(5), "order-1");
        assertRefused(1);

        manager.consume("email", consumer, Usage.items(5), "order-1");
    }

    private static final class CountingStorage implements Storage {

        private final Storage storage = Storage.inMemory();
        private int decisions;

        @Override
        public ReserveResult reserve(ReserveCommand command) {
            decisions++;
            return storage.reserve(command);
        }

        @Override
        public void commit(String consumer, String reservationId, Map<String, Long> actualAmounts) {
            storage.commit(consumer, reservationId, actualAmounts);
        }

        @Override
        public void release(String consumer, String reservationId) {
            storage.release(consumer, reservationId);
        }

        @Override
        public void update(String consumer, List<CounterUpdate> updates) {
            storage.update(consumer, updates);
        }

        @Override
        public List<Long> read(String consumer, List<Counter> counters, Instant now) {
            return storage.read(consumer, counters, now);
        }
    }
}
