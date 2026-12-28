package io.borrelguard.usage;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;

/**
 * How much of a resource a piece of work uses.
 *
 * <pre>{@code
 * Usage.bytes(file.size());
 * Usage.of(5, MB);
 * Usage.tokens(1_200).and(Usage.of(3, CENT));   // counts against two quotas at once
 * }</pre>
 */
public final class Usage {

    /**
     * The largest amount that borrelguard counts: 2<sup>53</sup> - 1, about 9 petabytes.
     *
     * <p>Redis scripts calculate with doubles, and a double is exact only up to this number.
     */
    public static final long MAX_AMOUNT = (1L << 53) - 1;

    private static final Usage NONE = new Usage(Map.of());

    private final Map<String, Long> amountsByBaseUnit;

    private Usage(Map<String, Long> amountsByBaseUnit) {
        this.amountsByBaseUnit = Collections.unmodifiableMap(new TreeMap<>(amountsByBaseUnit));
    }

    /** An amount in any unit, such as {@code Usage.of(5, MB)}. */
    public static Usage of(long amount, Unit unit) {
        return new Usage(Map.of(unit.base(), unit.toBaseUnits(amount)));
    }

    /** A length of time, for resources such as video minutes. Parts of a millisecond are dropped. */
    public static Usage of(Duration duration) {
        return of(duration.toMillis(), Unit.MILLISECOND);
    }

    public static Usage bytes(long amount) {
        return of(amount, Unit.BYTE);
    }

    public static Usage tokens(long amount) {
        return of(amount, Unit.TOKEN);
    }

    public static Usage items(long amount) {
        return of(amount, Unit.ITEM);
    }

    /** One item: one email, one report, one seat. */
    public static Usage one() {
        return items(1);
    }

    /** No usage at all. It fits a resource that has rate or concurrency limits but no quota. */
    public static Usage none() {
        return NONE;
    }

    /** Combines two usages. Amounts with the same base unit are added together. */
    public Usage and(Usage other) {
        Map<String, Long> combined = new TreeMap<>(amountsByBaseUnit);
        other.amountsByBaseUnit.forEach((base, amount) -> combined.merge(base, amount, Usage::addCapped));
        return new Usage(combined);
    }

    /** The amount in base units, or empty if this usage says nothing about the unit. */
    public OptionalLong amountOf(String baseUnit) {
        Long amount = amountsByBaseUnit.get(baseUnit);
        return amount == null ? OptionalLong.empty() : OptionalLong.of(amount);
    }

    /** The units that this usage has an amount for. */
    public Set<String> baseUnits() {
        return amountsByBaseUnit.keySet();
    }

    private static long addCapped(long first, long second) {
        return Math.min(first + second, MAX_AMOUNT);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Usage usage && amountsByBaseUnit.equals(usage.amountsByBaseUnit);
    }

    @Override
    public int hashCode() {
        return amountsByBaseUnit.hashCode();
    }

    /** For example {@code "1200 tokens, 3 cents"}. */
    @Override
    public String toString() {
        if (amountsByBaseUnit.isEmpty()) {
            return "nothing";
        }
        return amountsByBaseUnit.entrySet().stream()
                .map(entry -> entry.getValue() + " " + entry.getKey())
                .reduce((left, right) -> left + ", " + right)
                .orElseThrow();
    }
}
