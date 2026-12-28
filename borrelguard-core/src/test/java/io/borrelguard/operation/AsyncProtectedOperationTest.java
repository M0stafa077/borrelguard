package io.borrelguard.operation;

import static io.borrelguard.usage.Unit.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.borrelguard.QuotaManager;
import io.borrelguard.exception.ConcurrencyLimitExceededException;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.usage.Usage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AsyncProtectedOperationTest {

    private final QuotaManager manager = QuotaManager.builder().storage(Storage.inMemory()).build()
            .define(Resource.named("chat")
                    .quota(Quota.of("tokens").limit(100, TOKEN).perMonth())
                    .maxConcurrent(1)
                    .build());

    private final CompletableFuture<Integer> answer = new CompletableFuture<>();

    private final AsyncProtectedOperation<String, Integer> chat = manager.protect("chat", String.class)
            .forConsumer(userId -> userId)
            .reserve(userId -> Usage.tokens(40))
            .asyncAction(userId -> answer)
            .measure(tokens -> Usage.tokens(tokens));

    @AfterEach
    void close() {
        manager.close();
    }

    private long usedTokens() {
        return manager.usage("chat", "ann").quota("tokens").used();
    }

    @Test
    void measuresWhenTheWorkIsDone() {
        CompletableFuture<Integer> result = chat.execute("ann");
        assertThat(usedTokens()).isEqualTo(40);

        answer.complete(25);

        assertThat(result).isCompletedWithValue(25);
        assertThat(usedTokens()).isEqualTo(25);
    }

    @Test
    void failsTheFutureWhenALimitIsReached() {
        chat.execute("ann");

        assertThatThrownBy(() -> chat.execute("ann").join())
                .hasCauseInstanceOf(ConcurrencyLimitExceededException.class);
    }

    @Test
    void givesTheEstimateBackWhenTheWorkFails() {
        CompletableFuture<Integer> result = chat.execute("ann");

        answer.completeExceptionally(new IllegalStateException("provider down"));

        assertThat(result).isCompletedExceptionally();
        assertThat(usedTokens()).isZero();
    }

    @Test
    void givesTheEstimateBackWhenTheWorkDoesNotEvenStart() {
        var broken = manager.protect("chat", String.class)
                .forConsumer(userId -> userId)
                .reserve(userId -> Usage.tokens(40))
                .<Integer>asyncAction(userId -> {
                    throw new IllegalStateException("no connection");
                });

        assertThatThrownBy(() -> broken.execute("ann").join()).hasRootCauseMessage("no connection");
        assertThat(usedTokens()).isZero();
    }

    @Test
    void showsTheOriginalErrorToTheFailureMeasure() {
        AtomicReference<Throwable> seen = new AtomicReference<>();
        var operation = chat.measureFailure((userId, failure) -> {
            seen.set(failure);
            return Usage.tokens(10);
        });

        operation.execute("ann");
        answer.completeExceptionally(new CompletionException(new IllegalStateException("provider down")));

        assertThat(seen.get()).isInstanceOf(IllegalStateException.class);
        assertThat(usedTokens()).isEqualTo(10);
    }
}
