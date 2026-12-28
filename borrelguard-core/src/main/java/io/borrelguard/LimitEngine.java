package io.borrelguard;

import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.Refusal;
import io.borrelguard.exception.StorageException;
import io.borrelguard.limit.Limit;
import io.borrelguard.limit.Resource;
import io.borrelguard.limit.StorageFailurePolicy;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.model.Charge;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import io.borrelguard.storage.model.ReservationTicket;
import io.borrelguard.storage.model.ReserveCommand;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.storage.model.ReserveResult.Refused;
import io.borrelguard.usage.LimitStatus;
import io.borrelguard.usage.ResourceUsage;
import io.borrelguard.usage.Usage;
import io.borrelguard.window.WindowSpan;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class LimitEngine {

    private final Storage storage;
    private final Clock clock;
    private final Duration rememberRequestsFor;
    private final LimitListener listener;

    LimitEngine(Storage storage, Clock clock, Duration rememberRequestsFor, LimitListener listener) {
        this.storage = storage;
        this.clock = clock;
        this.rememberRequestsFor = rememberRequestsFor;
        this.listener = listener;
    }

    Reservation reserve(Resource resource, String consumer, Usage estimate, String requestKey) {
        resource.requireCompleteUsage(estimate);
        Instant now = clock.instant();
        String id = requestKey == null ? UUID.randomUUID().toString() : reservationId(resource, requestKey);
        ReservationTicket ticket = ticket(resource, id, now, requestKey != null, false);

        boolean counted = admit(resource, consumer, estimate, resource.limits(), now, Optional.of(ticket));
        return new Reservation(this, resource, consumer, id, counted);
    }

    void consume(Resource resource, String consumer, Usage usage, String requestKey) {
        resource.requireCompleteUsage(usage);
        Instant now = clock.instant();
        Optional<ReservationTicket> ticket = Optional.ofNullable(requestKey)
                .map(key -> ticket(resource, reservationId(resource, key), now, true, true));

        List<Limit> limits = resource.limits().stream().filter(limit -> !limit.countsOnlyRunningWork()).toList();
        admit(resource, consumer, usage, limits, now, ticket);
    }

    void commit(Reservation reservation, Usage actual) {
        Resource resource = reservation.definition();
        if (actual != null) {
            resource.requireCompleteUsage(actual);
        }
        Usage known = actual == null ? Usage.none() : actual;
        Map<String, Long> amounts = new HashMap<>();
        for (Limit limit : resource.limits()) {
            limit.amountToKeep(known).ifPresent(amount -> amounts.put(limit.counterName(resource.name()), amount));
        }
        storage.commit(reservation.consumer(), reservation.id(), amounts);
        if (actual != null) {
            listener.onMeasured(resource.name(), reservation.consumer(), actual);
        }
    }

    void release(Reservation reservation) {
        storage.release(reservation.consumer(), reservation.id());
    }

    void giveBack(Resource resource, String consumer, Usage usage) {
        resource.requirePartialUsage(usage);
        List<CounterUpdate> updates = new ArrayList<>();
        forEachQuotaIn(resource, consumer, usage, (counter, span, amount) ->
                updates.add(CounterUpdate.add(counter, -amount, span.keepUntil())));
        storage.update(consumer, updates);
    }

    void setUsage(Resource resource, String consumer, Usage usage) {
        resource.requirePartialUsage(usage);
        List<CounterUpdate> updates = new ArrayList<>();
        forEachQuotaIn(resource, consumer, usage, (counter, span, amount) -> {
            updates.add(CounterUpdate.set(counter, amount, span.keepUntil()));
            if (span.isSliding()) {
                Counter previous = new Counter(counter.limit(), span.previousStart());
                updates.add(CounterUpdate.set(previous, 0, span.keepUntil()));
            }
        });
        storage.update(consumer, updates);
    }

    ResourceUsage usage(Resource resource, String consumer) {
        Instant now = clock.instant();
        List<WindowSpan> spans = new ArrayList<>();
        List<Counter> counters = new ArrayList<>();
        for (Limit limit : resource.limits()) {
            WindowSpan span = limit.window().spanAt(consumer, now);
            String name = limit.counterName(resource.name());
            spans.add(span);
            counters.add(new Counter(name, span.start()));
            counters.add(new Counter(name, span.isSliding() ? span.previousStart() : span.start()));
        }

        List<Long> amounts = storage.read(consumer, counters, now);
        List<LimitStatus> statuses = new ArrayList<>();
        for (int i = 0; i < resource.limits().size(); i++) {
            Limit limit = resource.limits().get(i);
            long current = amounts.get(2 * i);
            long previous = amounts.get(2 * i + 1);
            statuses.add(limit.status(spans.get(i), limit.maximumFor(consumer), current, previous));
        }
        return new ResourceUsage(statuses);
    }

    void cleanUp() {
        storage.cleanUp(clock.instant());
    }

    static String reservationId(Resource resource, String requestKey) {
        return resource.name() + ":" + requestKey;
    }

    private ReservationTicket ticket(
            Resource resource, String id, Instant now, boolean replayable, boolean committed) {
        Instant expiresAt = now.plus(resource.reservationTimeout());
        return new ReservationTicket(id, expiresAt, expiresAt.plus(rememberRequestsFor), replayable, committed);
    }

    private boolean admit(Resource resource, String consumer, Usage usage, List<Limit> limits, Instant now,
            Optional<ReservationTicket> ticket) {
        List<Charge> charges = limits.stream().map(limit -> limit.charge(resource, consumer, usage, now)).toList();
        ReserveResult result;
        try {
            result = storage.reserve(new ReserveCommand(consumer, charges, now, ticket));
        } catch (StorageException e) {
            listener.onStorageFailure(resource.name(), e);
            if (resource.storageFailurePolicy() == StorageFailurePolicy.REFUSE) {
                throw e;
            }
            return false;
        }
        if (result instanceof Refused refused) {
            LimitExceededException refusal = explain(refused, resource, consumer, now);
            listener.onRefused(refusal);
            throw refusal;
        }
        listener.onAdmitted(resource.name(), consumer, usage);
        return true;
    }

    private static LimitExceededException explain(Refused refused, Resource resource, String consumer, Instant now) {
        Charge charge = refused.charge();
        Limit limit = resource.limits().stream()
                .filter(candidate -> candidate.counterName(resource.name()).equals(charge.limitName()))
                .findFirst()
                .orElseThrow();
        LimitStatus status = limit.status(charge.window(), charge.limit(), refused.current(), refused.previous());
        Optional<Duration> retryAfter = charge.fitsAt(refused.current(), refused.previous())
                .map(fitsAt -> Duration.between(now, fitsAt));
        return limit.exceeded(new Refusal(resource.name(), consumer, status, charge.amount(), retryAfter));
    }

    private void forEachQuotaIn(Resource resource, String consumer, Usage usage, QuotaAction action) {
        Instant now = clock.instant();
        resource.quotas().forEach(quota -> usage.amountOf(quota.unit()).ifPresent(amount -> {
            WindowSpan span = quota.window().spanAt(consumer, now);
            action.apply(new Counter(quota.counterName(resource.name()), span.start()), span, amount);
        }));
    }

    @FunctionalInterface
    private interface QuotaAction {
        void apply(Counter counter, WindowSpan span, long amount);
    }
}
