package io.borrelguard;

import static io.borrelguard.usage.Unit.GB;
import static io.borrelguard.usage.Unit.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.QuotaExceededException;
import io.borrelguard.exception.StorageException;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Rate;
import io.borrelguard.limit.Resource;
import io.borrelguard.limit.StorageFailurePolicy;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import io.borrelguard.storage.model.ReserveCommand;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.support.MutableClock;
import io.borrelguard.usage.LimitStatus;
import io.borrelguard.usage.Unit;
import io.borrelguard.usage.Usage;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class QuotaManagerTest {

    private final MutableClock clock = new MutableClock("2026-12-27T12:00:00Z");
    private final QuotaManager manager = managerOn(Storage.inMemory());

    private QuotaManager managerOn(Storage storage) {
        return QuotaManager.builder().storage(storage).clock(clock).build();
    }

    @Test
    void needsAStorage() {
        assertThatThrownBy(() -> QuotaManager.builder().build()).hasMessageContaining("Choose a storage");
    }

    @Test
    void explainsAnUnknownResource() {
        manager.define(Resource.named("email").quota(Quota.of("emails").limit(1).perDay()).build());

        assertThatThrownBy(() -> manager.protect("emial", String.class))
                .hasMessage("Unknown resource 'emial'. Defined resources: [email]");
    }

    @Test
    void findsADefinedResource() {
        Resource email = Resource.named("email").quota(Quota.of("emails").limit(1).perDay()).build();
        manager.define(email);

        assertThat(manager.resource("email")).isSameAs(email);
        assertThatThrownBy(() -> manager.resource("emial"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown resource 'emial'. Defined resources: [email]");
    }

    @Test
    void rejectsTheSameResourceTwice() {
        Resource email = Resource.named("email").quota(Quota.of("emails").limit(1).perDay()).build();
        manager.define(email);

        assertThatThrownBy(() -> manager.define(email)).hasMessageContaining("already defined");
    }

    @Test
    void sharesAQuotaBetweenResources() {
        Quota storage = Quota.of("storage").limitPerConsumer(userId -> 10, GB).perMonth();
        manager.define(Resource.named("photos").quota(storage).build());
        manager.define(Resource.named("videos").quota(storage).build());

        manager.consume("photos", "ann", Usage.of(4, GB));

        assertThat(manager.usage("videos", "ann").quota("storage").remaining()).isEqualTo(6_000_000_000L);
    }

    @Test
    void rejectsTwoRulesForTheSameQuotaName() {
        manager.define(Resource.named("photos").quota(Quota.of("storage").limit(10, GB).perMonth()).build());

        assertThatCode(() -> manager.define(
                Resource.named("music").quota(Quota.of("storage").limit(10, GB).perMonth()).build()))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> manager.define(
                Resource.named("videos").quota(Quota.of("storage").limit(20, GB).perMonth()).build()))
                .hasMessageContaining("The quota 'storage' has other rules in 'photos'");
    }

    @Test
    void rejectsAResourceWithoutLimitsOrWithTheSameLimitTwice() {
        assertThatThrownBy(() -> Resource.named("free").build()).hasMessageContaining("no limits");
        assertThatThrownBy(() -> Resource.named("busy")
                .rateLimit(Rate.of(1).perSecond())
                .rateLimit(Rate.of(100).perHour())
                .rateLimit(Rate.of(2).perSecond()))
                .hasMessageContaining("'rate-PT1S' twice");
    }

    @Test
    void explainsUsageInTheWrongUnit() {
        manager.define(Resource.named("chat").quota(Quota.of("tokens").limit(100, TOKEN).perDay()).build());

        assertThatThrownBy(() -> manager.consume("chat", "ann", Usage.bytes(5)))
                .hasMessage("The resource 'chat' has quotas for tokens, but the given usage is: 5 bytes");
        assertThatThrownBy(() -> manager.consume("chat", "ann"))
                .hasMessageContaining("1 items");
    }

    @Test
    void countsSeveralUnitsAtOnce() {
        Unit cent = Unit.of("cents");
        manager.define(Resource.named("chat")
                .quota(Quota.of("tokens").limit(1_000, TOKEN).perDay())
                .quota(Quota.of("budget").limit(500, cent).perMonth())
                .build());

        manager.consume("chat", "ann", Usage.tokens(200).and(Usage.of(3, cent)));

        assertThat(manager.usage("chat", "ann").quota("tokens").used()).isEqualTo(200);
        assertThat(manager.usage("chat", "ann").quota("budget").used()).isEqualTo(3);
        assertThatThrownBy(() -> manager.consume("chat", "ann", Usage.tokens(200)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void appliesAPlanChangeImmediatelyAndKeepsTheUsage() {
        Map<String, Long> plans = new HashMap<>(Map.of("ann", 10L));
        manager.define(Resource.named("report").quota(Quota.of("reports").limitPerConsumer(plans::get).perMonth()).build());
        manager.consume("report", "ann", Usage.items(10));

        plans.put("ann", 50L);
        manager.consume("report", "ann", Usage.items(5));
        plans.put("ann", 5L);

        LimitStatus status = manager.usage("report", "ann").quota("reports");
        assertThat(status.used()).isEqualTo(15);
        assertThat(status.remaining()).isZero();
        assertThatThrownBy(() -> manager.consume("report", "ann")).isInstanceOf(QuotaExceededException.class);
    }

    @Test
    void supportsBillingMonthsAndRetryTimes() {
        manager.define(Resource.named("report")
                .quota(Quota.of("reports").limit(1).perBillingMonth(userId -> LocalDate.parse("2026-01-30")))
                .build());
        manager.consume("report", "ann");

        assertThatThrownBy(() -> manager.consume("report", "ann"))
                .isInstanceOfSatisfying(LimitExceededException.class, refusal -> {
                    assertThat(refusal.status().resetsAt()).contains(Instant.parse("2026-12-30T00:00:00Z"));
                    assertThat(refusal.retryAfter()).contains(Duration.ofHours(60));
                    assertThat(refusal.resource()).isEqualTo("report");
                    assertThat(refusal.consumer()).isEqualTo("ann");
                    assertThat(refusal.getMessage()).doesNotContain("ann");
                });
    }

    @Test
    void acceptsAnyKindOfConsumerId() {
        manager.define(Resource.named("email").quota(Quota.of("emails").limit(1).perDay()).build());
        UUID id = UUID.randomUUID();

        manager.consume("email", id);
        manager.consume("email", 42L);

        assertThat(manager.usage("email", id.toString()).quota("emails").used()).isEqualTo(1);
        for (Object bad : new Object[] {null, "", "  ", "ann ", "a\nb", "x".repeat(201)}) {
            assertThatThrownBy(() -> manager.consume("email", bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void releasesAReservationThatWasNotCommitted() {
        manager.define(Resource.named("email").quota(Quota.of("emails").limit(5).perDay()).build());

        try (Reservation forgotten = manager.reserve("email", "ann", Usage.items(2))) {
            assertThat(forgotten.resource()).isEqualTo("email");
        }
        try (Reservation used = manager.reserve("email", "ann", Usage.items(3))) {
            used.commit();
        }

        assertThat(manager.usage("email", "ann").quota("emails").used()).isEqualTo(3);
    }

    @Test
    void tellsListenersAndSurvivesTheirErrors() {
        List<String> events = new ArrayList<>();
        LimitListener broken = new LimitListener() {
            @Override
            public void onAdmitted(String resource, String consumer, Usage estimate) {
                throw new IllegalStateException("broken listener");
            }
        };
        LimitListener recorder = new LimitListener() {
            @Override
            public void onAdmitted(String resource, String consumer, Usage estimate) {
                events.add("admitted " + estimate);
            }

            @Override
            public void onMeasured(String resource, String consumer, Usage actual) {
                events.add("measured " + actual);
            }

            @Override
            public void onRefused(LimitExceededException refusal) {
                events.add("refused " + refusal.requested());
            }
        };
        QuotaManager observed = QuotaManager.builder().storage(Storage.inMemory())
                .listener(broken).listener(recorder).build()
                .define(Resource.named("email").quota(Quota.of("emails").limit(5).perDay()).build());

        observed.reserve("email", "ann", Usage.items(4)).commit(Usage.items(3));
        assertThatThrownBy(() -> observed.consume("email", "ann", Usage.items(9)))
                .isInstanceOf(QuotaExceededException.class);

        assertThat(events).containsExactly("admitted 4 items", "measured 3 items", "refused 9");
    }

    @Test
    void refusesOrAllowsWhenTheStorageIsDown() {
        QuotaManager offline = managerOn(new BrokenStorage())
                .define(Resource.named("strict").quota(Quota.of("strict").limit(5).perDay()).build())
                .define(Resource.named("relaxed").quota(Quota.of("relaxed").limit(5).perDay())
                        .whenStorageFails(StorageFailurePolicy.ALLOW).build());

        var strict = offline.protect("strict", String.class).forConsumer(id -> id).action(id -> "done");
        var relaxed = offline.protect("relaxed", String.class).forConsumer(id -> id).action(id -> "done");

        assertThatThrownBy(() -> strict.execute("ann")).isInstanceOf(StorageException.class);
        assertThat(relaxed.execute("ann")).isEqualTo("done");
    }

    @Test
    void returnsTheResultWhenTheStorageFailsAfterTheWork() {
        BrokenStorage storage = new BrokenStorage();
        storage.admits = true;
        var work = managerOn(storage)
                .define(Resource.named("email").quota(Quota.of("emails").limit(5).perDay()).build())
                .protect("email", String.class).forConsumer(id -> id).action(id -> "done");

        assertThat(work.execute("ann")).isEqualTo("done");
    }

    private static final class BrokenStorage implements Storage {

        private boolean admits;

        private static StorageException down() {
            return new StorageException("The database is down", null);
        }

        @Override
        public ReserveResult reserve(ReserveCommand command) {
            if (admits) {
                return ReserveResult.admitted();
            }
            throw down();
        }

        @Override
        public void commit(String consumer, String reservationId, Map<String, Long> actualAmounts) {
            throw down();
        }

        @Override
        public void release(String consumer, String reservationId) {
            throw down();
        }

        @Override
        public void update(String consumer, List<CounterUpdate> updates) {
            throw down();
        }

        @Override
        public List<Long> read(String consumer, List<Counter> counters, Instant now) {
            throw down();
        }
    }
}
