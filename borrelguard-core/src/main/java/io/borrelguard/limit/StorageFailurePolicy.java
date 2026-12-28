package io.borrelguard.limit;

/** What happens to a request when the storage can't be reached. */
public enum StorageFailurePolicy {

    /**
     * Stop the request with a {@link io.borrelguard.exception.StorageException}. This protects your costs,
     * and it is the default.
     */
    REFUSE,

    /** Let the request through without counting it. This keeps your application available. */
    ALLOW
}
