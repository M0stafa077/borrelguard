package io.borrelguard.storage.model;

/** The answer of a storage to a {@link ReserveCommand}. */
public sealed interface ReserveResult {

    /** All charges were added, or an earlier attempt with the same ID had already added them. */
    record Admitted() implements ReserveResult {}

    /**
     * Nothing was added, because one charge doesn't fit.
     *
     * @param charge   the first charge that doesn't fit
     * @param current  the stored usage of its window
     * @param previous the stored usage of the window before, or 0 if that window doesn't count
     */
    record Refused(Charge charge, long current, long previous) implements ReserveResult {}

    static ReserveResult admitted() {
        return new Admitted();
    }

    static ReserveResult refused(Charge charge, long current, long previous) {
        return new Refused(charge, current, previous);
    }
}
