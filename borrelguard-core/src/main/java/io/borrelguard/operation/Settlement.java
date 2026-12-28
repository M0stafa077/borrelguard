package io.borrelguard.operation;

import io.borrelguard.Reservation;
import io.borrelguard.exception.StorageException;
import io.borrelguard.usage.Usage;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

record Settlement<T, R>(
        Function<? super R, Usage> measure, BiFunction<? super T, ? super Throwable, Usage> usageOnError) {

    private static final Logger LOG = System.getLogger(ProtectedOperation.class.getName());

    static <T, R> Settlement<T, R> keepEstimate() {
        return new Settlement<>(null, null);
    }

    Settlement<T, R> withMeasure(Function<? super R, Usage> newMeasure) {
        return new Settlement<>(newMeasure, usageOnError);
    }

    Settlement<T, R> withUsageOnError(BiFunction<? super T, ? super Throwable, Usage> newUsageOnError) {
        return new Settlement<>(measure, newUsageOnError);
    }

    void succeeded(Reservation reservation, R result) {
        if (measure == null) {
            store(reservation, reservation::commit);
        } else {
            commitMeasured(reservation, () -> measure.apply(result));
        }
    }

    void failed(Reservation reservation, T request, Throwable failure) {
        if (usageOnError == null) {
            store(reservation, reservation::release);
        } else {
            commitMeasured(reservation, () -> usageOnError.apply(request, failure));
        }
    }

    private static void commitMeasured(Reservation reservation, Supplier<Usage> measuring) {
        try {
            reservation.commit(measuring.get());
        } catch (StorageException e) {
            logStorageFailure(reservation, e);
        } catch (RuntimeException e) {
            LOG.log(Level.ERROR, "Could not measure the usage of '" + reservation.resource()
                    + "', so the estimate stays counted. Check the function that measures it.", e);
            store(reservation, reservation::commit);
        }
    }

    private static void store(Reservation reservation, Runnable change) {
        try {
            change.run();
        } catch (RuntimeException e) {
            logStorageFailure(reservation, e);
        }
    }

    private static void logStorageFailure(Reservation reservation, RuntimeException e) {
        LOG.log(Level.WARNING, "Could not store the final usage of '" + reservation.resource()
                + "'. The estimate stays counted until the reservation times out.", e);
    }
}
