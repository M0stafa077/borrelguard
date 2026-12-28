package io.borrelguard.usage;

import java.util.Objects;

/**
 * What a quota counts, such as bytes, tokens or pages.
 *
 * <p>Units with the same base can be mixed. {@link #MB} and {@link #GB} are both made of bytes, so a
 * usage of 5 MB counts against a limit of 10 GB.
 *
 * <p>Create your own unit with {@link #of(String)}: {@code Unit.of("pages")}.
 *
 * @param base the name of the smallest unit, in which all amounts are stored
 * @param size how many base units one of this unit holds
 */
public record Unit(String base, long size) {

    /** Counts things one by one. This is the unit of a quota that does not name one. */
    public static final Unit ITEM = of("items");

    /** LLM tokens. */
    public static final Unit TOKEN = of("tokens");

    /** One byte. */
    public static final Unit BYTE = of("bytes");

    /** 1,000 bytes. */
    public static final Unit KB = BYTE.times(1_000);

    /** 1,000,000 bytes. */
    public static final Unit MB = KB.times(1_000);

    /** 1,000,000,000 bytes. */
    public static final Unit GB = MB.times(1_000);

    /** 1,000,000,000,000 bytes. */
    public static final Unit TB = GB.times(1_000);

    /** 1,024 bytes. */
    public static final Unit KIB = BYTE.times(1_024);

    /** 1,024 KiB. */
    public static final Unit MIB = KIB.times(1_024);

    /** 1,024 MiB. */
    public static final Unit GIB = MIB.times(1_024);

    /** 1,024 GiB. */
    public static final Unit TIB = GIB.times(1_024);

    /** One millisecond of processing, video, calls and so on. */
    public static final Unit MILLISECOND = of("milliseconds");

    /** 1,000 milliseconds. */
    public static final Unit SECOND = MILLISECOND.times(1_000);

    /** 60 seconds. */
    public static final Unit MINUTE = SECOND.times(60);

    /** 60 minutes. */
    public static final Unit HOUR = MINUTE.times(60);

    public Unit {
        Objects.requireNonNull(base, "base");
        if (base.isBlank()) {
            throw new IllegalArgumentException("A unit needs a name");
        }
        if (size < 1) {
            throw new IllegalArgumentException("A unit must hold at least one base unit, but was " + size);
        }
    }

    /**
     * Creates a new base unit.
     *
     * @param name the plural name, which appears in error messages, such as {@code "pages"}
     */
    public static Unit of(String name) {
        return new Unit(name, 1);
    }

    /** Returns a larger unit with the same base: {@code Unit.of("eggs").times(12)} is a dozen. */
    public Unit times(long count) {
        return new Unit(base, Math.multiplyExact(size, count));
    }

    /** Converts an amount to base units. A result above {@link Usage#MAX_AMOUNT} becomes that maximum. */
    public long toBaseUnits(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("An amount can't be negative, but was " + amount);
        }
        return amount > Usage.MAX_AMOUNT / size ? Usage.MAX_AMOUNT : amount * size;
    }
}
