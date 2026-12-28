package io.borrelguard.limit;

import io.borrelguard.usage.Usage;
import java.util.Objects;
import java.util.function.ToLongFunction;

final class Maximum {

    private Maximum() {}

    static ToLongFunction<String> fixed(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("A limit can't be negative, but was " + amount);
        }
        return new Fixed(Math.min(amount, Usage.MAX_AMOUNT));
    }

    static ToLongFunction<String> perConsumer(ToLongFunction<String> lookup) {
        Objects.requireNonNull(lookup, "lookup");
        return consumer -> {
            long amount = lookup.applyAsLong(consumer);
            if (amount < 0) {
                throw new IllegalArgumentException("The limit of a consumer can't be negative, but was " + amount);
            }
            return Math.min(amount, Usage.MAX_AMOUNT);
        };
    }

    private record Fixed(long amount) implements ToLongFunction<String> {
        @Override
        public long applyAsLong(String consumer) {
            return amount;
        }
    }
}
