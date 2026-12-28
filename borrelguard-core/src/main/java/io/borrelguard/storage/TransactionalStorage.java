package io.borrelguard.storage;

import io.borrelguard.storage.model.Charge;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import io.borrelguard.storage.model.ReserveCommand;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.storage.model.StoredCharge;
import io.borrelguard.storage.model.StoredReservation;
import io.borrelguard.storage.model.StoredReservation.State;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * All the rules for counting, for any database that can lock one consumer at a time.
 *
 * <p>This is the template method pattern. This class decides what to do, and a subclass provides the
 * three steps that depend on the database:
 *
 * <ol>
 *   <li>{@link #inTransaction} runs work while no other thread or process can change the consumer.
 *   <li>{@link #findConsumersToRefund} finds consumers with expired reservations.
 *   <li>{@link #deleteForgotten} deletes old rows.
 * </ol>
 */
public abstract class TransactionalStorage implements Storage {

    /**
     * Runs the work in one transaction, with an exclusive lock on the consumer.
     *
     * <p>The lock is what makes borrelguard correct. Without it, two requests could both see the last
     * free unit and both take it.
     */
    protected abstract <R> R inTransaction(String consumer, Function<Ledger, R> work);

    /** Finds the consumers with a reservation whose {@link StoredReservation#refundAt()} has passed. */
    protected abstract Collection<String> findConsumersToRefund(Instant now);

    /** Deletes counters after their {@code keepUntil} and reservations after their {@code forgetAt}. */
    protected abstract void deleteForgotten(Instant now);

    @Override
    public final ReserveResult reserve(ReserveCommand command) {
        return inTransaction(command.consumer(), ledger -> {
            refundExpired(ledger, command.now());
            if (command.mayBeRetry() && isAlreadyPaidFor(ledger, command)) {
                return ReserveResult.admitted();
            }
            return checkAndCharge(ledger, command);
        });
    }

    @Override
    public final void commit(String consumer, String reservationId, Map<String, Long> actualAmounts) {
        inTransaction(consumer, ledger -> {
            ledger.findReservation(reservationId)
                    .filter(reservation -> reservation.state() != State.COMMITTED)
                    .ifPresent(reservation -> {
                        StoredReservation corrected = changeCharges(ledger, reservation, charge ->
                                actualAmounts.getOrDefault(charge.counter().limit(), charge.amount()));
                        finish(ledger, corrected.withState(State.COMMITTED));
                    });
            return true;
        });
    }

    @Override
    public final void release(String consumer, String reservationId) {
        inTransaction(consumer, ledger -> {
            ledger.findReservation(reservationId)
                    .filter(reservation -> reservation.state() == State.OPEN)
                    .ifPresent(reservation ->
                            finish(ledger, giveBackAll(ledger, reservation).withState(State.RELEASED)));
            return true;
        });
    }

    @Override
    public final void update(String consumer, List<CounterUpdate> updates) {
        inTransaction(consumer, ledger -> {
            for (CounterUpdate update : updates) {
                long current = ledger.readCounter(update.counter());
                ledger.writeCounter(update.counter(), update.applyTo(current), update.keepUntil());
            }
            return true;
        });
    }

    @Override
    public final List<Long> read(String consumer, List<Counter> counters, Instant now) {
        return inTransaction(consumer, ledger -> {
            refundExpired(ledger, now);
            return counters.stream().map(ledger::readCounter).toList();
        });
    }

    @Override
    public final void cleanUp(Instant now) {
        for (String consumer : findConsumersToRefund(now)) {
            inTransaction(consumer, ledger -> {
                refundExpired(ledger, now);
                return true;
            });
        }
        deleteForgotten(now);
    }

    private static boolean isAlreadyPaidFor(Ledger ledger, ReserveCommand command) {
        String id = command.ticket().orElseThrow().id();
        StoredReservation earlier = ledger.findReservation(id).orElse(null);
        if (earlier == null) {
            return false;
        }
        if (earlier.coversRetryAt(command.now())) {
            return true;
        }
        if (earlier.state() == State.OPEN) {
            giveBackAll(ledger, earlier);
        }
        ledger.deleteReservation(id);
        return false;
    }

    private static ReserveResult checkAndCharge(Ledger ledger, ReserveCommand command) {
        for (Charge charge : command.charges()) {
            long current = ledger.readCounter(charge.counter());
            long previous = charge.previousCounter().map(ledger::readCounter).orElse(0L);
            if (!charge.fits(current, previous)) {
                return ReserveResult.refused(charge, current, previous);
            }
        }
        for (Charge charge : command.charges()) {
            add(ledger, charge.counter(), charge.amount(), charge.window().keepUntil());
        }
        command.ticket().ifPresent(ticket ->
                ledger.saveReservation(StoredReservation.of(ticket, command.charges())));
        return ReserveResult.admitted();
    }

    private static void refundExpired(Ledger ledger, Instant now) {
        for (StoredReservation expired : ledger.findReservationsToRefund(now)) {
            ledger.saveReservation(changeCharges(ledger, expired, charge ->
                    charge.isRefundable() ? 0 : charge.amount()));
        }
    }

    private static StoredReservation giveBackAll(Ledger ledger, StoredReservation reservation) {
        return changeCharges(ledger, reservation, charge -> 0);
    }

    private static StoredReservation changeCharges(
            Ledger ledger, StoredReservation reservation, AmountRule newAmount) {
        return reservation.withCharges(charge -> {
            long amount = newAmount.amountFor(charge);
            add(ledger, charge.counter(), amount - charge.amount(), charge.keepUntil());
            return charge.withAmount(amount);
        });
    }

    private static void add(Ledger ledger, Counter counter, long amount, Instant keepUntil) {
        if (amount != 0) {
            CounterUpdate update = CounterUpdate.add(counter, amount, keepUntil);
            ledger.writeCounter(counter, update.applyTo(ledger.readCounter(counter)), keepUntil);
        }
    }

    private static void finish(Ledger ledger, StoredReservation reservation) {
        if (reservation.replayable()) {
            ledger.saveReservation(reservation);
        } else {
            ledger.deleteReservation(reservation.id());
        }
    }

    @FunctionalInterface
    private interface AmountRule {
        long amountFor(StoredCharge charge);
    }
}
