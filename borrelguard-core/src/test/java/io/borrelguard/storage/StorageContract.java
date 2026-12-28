package io.borrelguard.storage;

import static io.borrelguard.usage.Unit.GB;
import static io.borrelguard.usage.Unit.MB;
import static io.borrelguard.usage.Unit.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.borrelguard.QuotaManager;
import io.borrelguard.Reservation;
import io.borrelguard.exception.ConcurrencyLimitExceededException;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.QuotaExceededException;
import io.borrelguard.exception.RateLimitExceededException;
import io.borrelguard.limit.CrashPolicy;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Rate;
import io.borrelguard.limit.Resource;
import io.borrelguard.support.MutableClock;
import io.borrelguard.usage.Usage;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What every storage must do. Each storage has a small test class that extends this one. */
public abstract class StorageContract {

    private MutableClock clock;
    private String consumer;
    private Storage storage;
    private QuotaManager manager;

    /** Returns a storage that may contain data of other consumers. */
    protected abstract Storage storage();

    @BeforeEach
    void createManager() {
        clock = new MutableClock("2090-03-15T12:00:00Z");
        consumer = "user-" + UUID.randomUUID();
        storage = storage();
        manager = managerOn(storage);
    }

    @AfterEach
    void closeManager() {
        manager.close();
    }

    private QuotaManager managerOn(Storage usedStorage) {
        Quota tokens = Quota.of("tokens").limit(100, TOKEN).perMonth();
        return QuotaManager.builder().storage(usedStorage).clock(clock).build()
                .define(Resource.named("chat").quota(tokens).build())
                .define(Resource.named("kind-chat")
                        .quota(Quota.of("kind-tokens").limit(100, TOKEN).perMonth())
                        .whenWorkCrashes(CrashPolicy.REFUND)
                        .build())
                .define(Resource.named("two-quotas")
                        .quota(Quota.of("wide").limit(1_000).perDay())
                        .quota(Quota.of("narrow").limit(10).perDay())
                        .build())
                .define(Resource.named("search").rateLimit(Rate.of(10).perMinute()).build())
                .define(Resource.named("render").maxConcurrent(2).build())
                .define(Resource.named("rolling").quota(Quota.of("rolling").limit(100).perLast(Duration.ofHours(1))).build())
                .define(Resource.named("seats").quota(Quota.of("seats").limit(5).neverResets()).build())
                .define(Resource.named("huge").quota(Quota.of("huge").limit(Quota.UNLIMITED).perYear()).build());
    }

    private long usedTokens() {
        return manager.usage("chat", consumer).quota("tokens").used();
    }

    @Test
    void refusesWhatDoesNotFitAndCountsNothingForIt() {
        manager.consume("chat", consumer, Usage.tokens(90));

        assertThatThrownBy(() -> manager.consume("chat", consumer, Usage.tokens(11)))
                .isInstanceOfSatisfying(QuotaExceededException.class, refusal -> {
                    assertThat(refusal.status().used()).isEqualTo(90);
                    assertThat(refusal.status().remaining()).isEqualTo(10);
                    assertThat(refusal.requested()).isEqualTo(11);
                });

        assertThat(usedTokens()).isEqualTo(90);
        manager.consume("chat", consumer, Usage.tokens(10));
        assertThat(usedTokens()).isEqualTo(100);
    }

    @Test
    void countsEitherAllQuotasOrNone() {
        manager.consume("two-quotas", consumer, Usage.items(8));

        assertThatThrownBy(() -> manager.consume("two-quotas", consumer, Usage.items(3)))
                .hasMessageContaining("'narrow'");

        assertThat(manager.usage("two-quotas", consumer).quota("wide").used()).isEqualTo(8);
    }

    @Test
    void replacesTheEstimateWithTheRealUsage() {
        Reservation tooHigh = manager.reserve("chat", consumer, Usage.tokens(50));
        assertThat(usedTokens()).isEqualTo(50);
        tooHigh.commit(Usage.tokens(20));
        assertThat(usedTokens()).isEqualTo(20);

        Reservation tooLow = manager.reserve("chat", consumer, Usage.tokens(80));
        tooLow.commit(Usage.tokens(130));
        assertThat(usedTokens()).isEqualTo(150);
        assertThatThrownBy(() -> manager.consume("chat", consumer, Usage.tokens(1)))
                .isInstanceOf(QuotaExceededException.class);
    }

    @Test
    void givesEverythingBackOnRelease() {
        Reservation reservation = manager.reserve("chat", consumer, Usage.tokens(60));

        reservation.release();
        reservation.release();

        assertThat(usedTokens()).isZero();
    }

    @Test
    void countsOnlyTheFirstCommit() {
        Reservation reservation = manager.reserve("chat", consumer, Usage.tokens(10));

        reservation.commit(Usage.tokens(15));
        reservation.commit(Usage.tokens(40));
        reservation.release();

        assertThat(usedTokens()).isEqualTo(15);
    }

    @Test
    void startsFromZeroInTheNextWindow() {
        manager.consume("chat", consumer, Usage.tokens(100));

        clock.moveTo("2090-04-01T00:00:00Z");

        assertThat(usedTokens()).isZero();
        manager.consume("chat", consumer, Usage.tokens(100));
    }

    @Test
    void correctsTheWindowInWhichTheWorkStarted() {
        Reservation reservation = manager.reserve("chat", consumer, Usage.tokens(50));

        clock.moveTo("2090-04-01T00:00:00Z");
        reservation.commit(Usage.tokens(70));

        assertThat(usedTokens()).isZero();
    }

    @Test
    void slidesTheRateLimit() {
        clock.moveTo("2090-03-15T12:00:59Z");
        IntStream.range(0, 10).forEach(i -> manager.consume("search", consumer));

        clock.moveTo("2090-03-15T12:01:06Z");
        manager.consume("search", consumer);
        assertThatThrownBy(() -> manager.consume("search", consumer))
                .isInstanceOfSatisfying(RateLimitExceededException.class, refusal -> {
                    clock.advance(refusal.retryAfter().orElseThrow());
                    manager.consume("search", consumer);
                });
    }

    @Test
    void freesASlotWhenTheWorkIsDone() {
        Reservation first = manager.reserve("render", consumer, Usage.none());
        Reservation second = manager.reserve("render", consumer, Usage.none());
        assertThatThrownBy(() -> manager.reserve("render", consumer, Usage.none()))
                .isInstanceOf(ConcurrencyLimitExceededException.class);

        first.commit();
        Reservation third = manager.reserve("render", consumer, Usage.none());

        second.release();
        third.commit();
        assertThat(manager.usage("render", consumer).limits().get(0).used()).isZero();
    }

    @Test
    void freesTheSlotOfCrashedWork() {
        manager.reserve("render", consumer, Usage.none());
        manager.reserve("render", consumer, Usage.none());

        clock.advance(Duration.ofMinutes(15));

        manager.reserve("render", consumer, Usage.none());
        assertThat(manager.usage("render", consumer).limits().get(0).used()).isEqualTo(1);
    }

    @Test
    void chargesTheEstimateOfCrashedWorkByDefault() {
        manager.reserve("chat", consumer, Usage.tokens(30));

        clock.advance(Duration.ofHours(1));

        assertThat(usedTokens()).isEqualTo(30);
    }

    @Test
    void refundsCrashedWorkIfAskedTo() {
        Reservation slow = manager.reserve("kind-chat", consumer, Usage.tokens(30));

        clock.advance(Duration.ofHours(1));
        assertThat(manager.usage("kind-chat", consumer).quota("kind-tokens").used()).isZero();

        slow.commit(Usage.tokens(25));
        assertThat(manager.usage("kind-chat", consumer).quota("kind-tokens").used()).isEqualTo(25);
    }

    @Test
    void doesNotCountARetryAgain() {
        manager.reserve("chat", consumer, Usage.tokens(80), "order-1").commit(Usage.tokens(90));

        Reservation retry = manager.reserve("chat", consumer, Usage.tokens(80), "order-1");
        retry.commit(Usage.tokens(95));
        manager.consume("chat", consumer, Usage.tokens(5), "order-2");
        manager.consume("chat", consumer, Usage.tokens(5), "order-2");

        assertThat(usedTokens()).isEqualTo(95);
    }

    @Test
    void countsARetryAfterAFailedOrCrashedAttempt() {
        manager.reserve("chat", consumer, Usage.tokens(40), "failed").release();
        manager.reserve("chat", consumer, Usage.tokens(40), "failed").commit(Usage.tokens(30));
        assertThat(usedTokens()).isEqualTo(30);

        manager.reserve("chat", consumer, Usage.tokens(60), "crashed");
        clock.advance(Duration.ofMinutes(15));
        manager.reserve("chat", consumer, Usage.tokens(60), "crashed").commit(Usage.tokens(50));
        assertThat(usedTokens()).isEqualTo(80);
    }

    @Test
    void forgetsARequestKeyAfterADay() {
        manager.consume("chat", consumer, Usage.tokens(10), "order-1");

        clock.advance(Duration.ofDays(2));
        storage.cleanUp(clock.instant());
        manager.consume("chat", consumer, Usage.tokens(10), "order-1");

        assertThat(usedTokens()).isEqualTo(20);
    }

    @Test
    void finishesAReservationOfAnotherProcess() {
        String id = manager.reserve("chat", consumer, Usage.tokens(40)).id();

        try (QuotaManager worker = managerOn(storage)) {
            worker.resume("chat", consumer, id).commit(Usage.tokens(12));
        }

        assertThat(usedTokens()).isEqualTo(12);
    }

    @Test
    void ignoresAnUnknownReservation() {
        manager.resume("chat", consumer, "unknown").commit(Usage.tokens(12));
        manager.resume("chat", consumer, "unknown").release();

        assertThat(usedTokens()).isZero();
    }

    @Test
    void givesUsageBackButNeverBelowZero() {
        manager.consume("seats", consumer, Usage.items(5));

        manager.giveBack("seats", consumer, Usage.one());
        assertThat(manager.usage("seats", consumer).quota("seats").used()).isEqualTo(4);

        manager.giveBack("seats", consumer, Usage.items(50));
        assertThat(manager.usage("seats", consumer).quota("seats").used()).isZero();
        manager.consume("seats", consumer, Usage.items(5));
    }

    @Test
    void setsTheUsageToAnExactNumber() {
        manager.consume("rolling", consumer, Usage.items(50));
        clock.advance(Duration.ofHours(1));
        manager.consume("rolling", consumer, Usage.items(20));

        manager.setUsage("rolling", consumer, Usage.items(7));

        assertThat(manager.usage("rolling", consumer).quota("rolling").used()).isEqualTo(7);
    }

    @Test
    void keepsConsumersApart() {
        List<String> similar = List.of(consumer + "ann", consumer + "Ann", consumer + "änn", consumer + "ann}{🙂:%");

        for (int i = 0; i < similar.size(); i++) {
            manager.consume("chat", similar.get(i), Usage.tokens(i + 1));
        }

        for (int i = 0; i < similar.size(); i++) {
            assertThat(manager.usage("chat", similar.get(i)).quota("tokens").used()).isEqualTo(i + 1);
        }
    }

    @Test
    void acceptsTheLongestConsumerAndKey() {
        String longest = (consumer + "x".repeat(200)).substring(0, 200);

        manager.reserve("chat", longest, Usage.tokens(3), "k".repeat(100)).commit();

        assertThat(manager.usage("chat", longest).quota("tokens").used()).isEqualTo(3);
    }

    @Test
    void countsVeryLargeNumbersExactly() {
        manager.consume("huge", consumer, Usage.items(Usage.MAX_AMOUNT - 1));
        manager.consume("huge", consumer, Usage.items(1));

        assertThat(manager.usage("huge", consumer).quota("huge").used()).isEqualTo(Usage.MAX_AMOUNT);
        assertThatThrownBy(() -> manager.consume("huge", consumer, Usage.items(1)))
                .isInstanceOf(QuotaExceededException.class);
    }

    @Test
    void cleansUpWithoutLosingWhatStillCounts() {
        manager.consume("chat", consumer, Usage.tokens(10));
        manager.consume("seats", consumer, Usage.items(3));
        manager.reserve("render", consumer, Usage.none());

        clock.advance(Duration.ofDays(3));
        storage.cleanUp(clock.instant());

        assertThat(usedTokens()).isEqualTo(10);
        assertThat(manager.usage("seats", consumer).quota("seats").used()).isEqualTo(3);
        assertThat(manager.usage("render", consumer).limits().get(0).used()).isZero();
    }

    @Test
    void neverPassesTheLimitUnderParallelRequests() throws Exception {
        List<Boolean> admitted = inParallel(300, () -> {
            try {
                manager.reserve("chat", consumer, Usage.tokens(1));
                return true;
            } catch (LimitExceededException refusal) {
                return false;
            }
        });

        assertThat(admitted.stream().filter(wasAdmitted -> wasAdmitted)).hasSize(100);
        assertThat(usedTokens()).isEqualTo(100);
    }

    @Test
    void losesNoCorrectionUnderParallelRequests() throws Exception {
        inParallel(200, () -> {
            Reservation reservation = manager.reserve("huge", consumer, Usage.items(10));
            reservation.commit(Usage.items(3));
            return true;
        });

        assertThat(manager.usage("huge", consumer).quota("huge").used()).isEqualTo(600);
    }

    @Test
    void countsTheSameKeyOnceUnderParallelRequests() throws Exception {
        inParallel(100, () -> {
            manager.consume("chat", consumer, Usage.tokens(5), "same-key");
            return true;
        });

        assertThat(usedTokens()).isEqualTo(5);
    }

    @Test
    void understandsUnitsOfTheSameKind() {
        manager.define(Resource.named("upload").quota(Quota.of("bytes").limit(1, GB).perDay()).build());

        manager.consume("upload", consumer, Usage.of(999, MB));

        assertThat(manager.usage("upload", consumer).quota("bytes").remaining()).isEqualTo(1_000_000);
    }

    private static <R> List<R> inParallel(int times, Callable<R> work) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(16);
        try {
            List<R> results = new java.util.ArrayList<>();
            for (Future<R> future : threads.invokeAll(IntStream.range(0, times).mapToObj(i -> work).toList())) {
                results.add(future.get());
            }
            return results;
        } finally {
            threads.shutdownNow();
        }
    }
}
