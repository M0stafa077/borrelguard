package io.borrelguard.exception;

import io.borrelguard.usage.LimitStatus;
import java.time.Duration;
import java.util.Optional;

/**
 * Everything that is known about a refused request.
 *
 * @param resource   the name of the resource
 * @param consumer   who was refused
 * @param status     the limit that refused the request, and its usage at that moment
 * @param requested  how much the request asked for
 * @param retryAfter how long to wait, or empty if time alone doesn't help
 */
public record Refusal(
        String resource, String consumer, LimitStatus status, long requested, Optional<Duration> retryAfter) {}
