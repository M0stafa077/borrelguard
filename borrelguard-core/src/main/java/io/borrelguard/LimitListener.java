package io.borrelguard;

import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.StorageException;
import io.borrelguard.usage.Usage;

/**
 * Hears about every decision, for metrics, logs and alerts. Implement only the methods that you need.
 *
 * <p>The methods run in the thread of the request, so keep them fast. If one throws an exception,
 * borrelguard logs it and continues.
 */
public interface LimitListener {

    /** A request passed all limits. */
    default void onAdmitted(String resource, String consumer, Usage estimate) {}

    /** The work is done and its real usage is counted. */
    default void onMeasured(String resource, String consumer, Usage actual) {}

    /** A request was refused. */
    default void onRefused(LimitExceededException refusal) {}

    /** The storage failed when a request came in. */
    default void onStorageFailure(String resource, StorageException failure) {}
}
