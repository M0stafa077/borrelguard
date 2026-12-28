package io.borrelguard.usage;

import java.util.List;

/**
 * How far a consumer is with every limit of a resource.
 *
 * @param limits one status for each limit, in the order of the definition
 */
public record ResourceUsage(List<LimitStatus> limits) {

    public ResourceUsage {
        limits = List.copyOf(limits);
    }

    /**
     * Finds the status of one quota.
     *
     * @throws IllegalArgumentException if the resource has no quota with this name
     */
    public LimitStatus quota(String name) {
        return limits.stream()
                .filter(status -> status.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown quota: " + name));
    }
}
