package io.borrelguard.storage.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Names one stored number of a consumer: the usage of one limit in one window.
 *
 * @param limit       the name of the limit, such as {@code "quota:storage"}
 * @param windowStart when the window began
 */
public record Counter(String limit, Instant windowStart) {

    public Counter {
        Objects.requireNonNull(limit, "limit");
        Objects.requireNonNull(windowStart, "windowStart");
    }
}
