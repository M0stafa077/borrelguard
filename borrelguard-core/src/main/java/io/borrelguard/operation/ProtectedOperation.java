package io.borrelguard.operation;

import io.borrelguard.Reservation;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.usage.Usage;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Work that runs only within the limits of a resource. Create it once, and execute it for each request.
 * It is safe for use by many threads.
 *
 * @param <T> the type of the request
 * @param <R> the type of the result
 * @param <X> the checked exception that the work may throw
 */
public final class ProtectedOperation<T, R, X extends Exception> {

    private final Function<T, Reservation> reserve;
    private final Action<? super T, ? extends R, ? extends X> action;
    private final Settlement<T, R> settlement;

    ProtectedOperation(Function<T, Reservation> reserve,
            Action<? super T, ? extends R, ? extends X> action, Settlement<T, R> settlement) {
        this.reserve = reserve;
        this.action = Objects.requireNonNull(action, "action");
        this.settlement = settlement;
    }

    /** How to find the real usage in the result. Without this step, the estimate is final. */
    public ProtectedOperation<T, R, X> measure(Function<? super R, Usage> actualOf) {
        Objects.requireNonNull(actualOf, "actualOf");
        return new ProtectedOperation<>(reserve, action, settlement.withMeasure(actualOf));
    }

    /**
     * How much to count when the work fails. Without this step, failed work is free.
     *
     * <p>Use this if a failure can cost something too, such as a timeout after the provider did the work.
     */
    public ProtectedOperation<T, R, X> measureFailure(BiFunction<? super T, ? super Throwable, Usage> actualOf) {
        Objects.requireNonNull(actualOf, "actualOf");
        return new ProtectedOperation<>(reserve, action, settlement.withUsageOnError(actualOf));
    }

    /**
     * Checks the limits, runs the work, and counts what it really used.
     *
     * @throws LimitExceededException if a limit is reached. The work did not run
     * @throws io.borrelguard.exception.StorageException if the storage can't be reached, unless the resource
     *     allows that. The work did not run
     * @throws X if the work itself throws it
     */
    public R execute(T request) throws X {
        Reservation reservation = reserve.apply(request);
        R result;
        try {
            result = action.run(request);
        } catch (Throwable failure) {
            settlement.failed(reservation, request, failure);
            throw failure;
        }
        settlement.succeeded(reservation, result);
        return result;
    }
}
