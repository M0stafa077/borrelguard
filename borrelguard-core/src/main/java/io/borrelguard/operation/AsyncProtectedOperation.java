package io.borrelguard.operation;

import io.borrelguard.Reservation;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.usage.Usage;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Like {@link ProtectedOperation}, for work that returns before it is done.
 *
 * <p>The limits are checked in the calling thread. The real usage is stored in the thread that completes
 * the work. Both steps wait for the storage.
 *
 * @param <T> the type of the request
 * @param <R> the type of the result
 */
public final class AsyncProtectedOperation<T, R> {

    private final Function<T, Reservation> reserve;
    private final Function<? super T, ? extends CompletionStage<R>> action;
    private final Settlement<T, R> settlement;

    AsyncProtectedOperation(Function<T, Reservation> reserve,
            Function<? super T, ? extends CompletionStage<R>> action, Settlement<T, R> settlement) {
        this.reserve = reserve;
        this.action = Objects.requireNonNull(action, "action");
        this.settlement = settlement;
    }

    /** How to find the real usage in the result. Without this step, the estimate is final. */
    public AsyncProtectedOperation<T, R> measure(Function<? super R, Usage> actualOf) {
        Objects.requireNonNull(actualOf, "actualOf");
        return new AsyncProtectedOperation<>(reserve, action, settlement.withMeasure(actualOf));
    }

    /** How much to count when the work fails. Without this step, failed work is free. */
    public AsyncProtectedOperation<T, R> measureFailure(
            BiFunction<? super T, ? super Throwable, Usage> actualOf) {
        Objects.requireNonNull(actualOf, "actualOf");
        return new AsyncProtectedOperation<>(reserve, action, settlement.withUsageOnError(actualOf));
    }

    /**
     * Checks the limits and starts the work.
     *
     * @return the result of the work. If a limit is reached, the future fails with a
     *     {@link LimitExceededException}. This method itself never throws
     */
    public CompletableFuture<R> execute(T request) {
        Reservation reservation;
        try {
            reservation = reserve.apply(request);
        } catch (RuntimeException refusal) {
            return CompletableFuture.failedFuture(refusal);
        }
        return start(request).whenComplete((result, failure) -> {
            if (failure == null) {
                settlement.succeeded(reservation, result);
            } else {
                settlement.failed(reservation, request, unwrap(failure));
            }
        });
    }

    private CompletableFuture<R> start(T request) {
        try {
            return action.apply(request).toCompletableFuture();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private static Throwable unwrap(Throwable failure) {
        boolean wrapped = failure instanceof CompletionException && failure.getCause() != null;
        return wrapped ? failure.getCause() : failure;
    }
}
