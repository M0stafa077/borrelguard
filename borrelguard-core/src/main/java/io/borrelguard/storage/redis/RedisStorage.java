package io.borrelguard.storage.redis;

import io.borrelguard.storage.Storage;
import io.borrelguard.storage.model.Charge;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import io.borrelguard.storage.model.ReservationTicket;
import io.borrelguard.storage.model.ReserveCommand;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.storage.model.StoredReservation.State;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Counts in Redis 5 or newer, including a Redis cluster. Valkey works too.
 *
 * <p>The rules are the same as in {@link io.borrelguard.storage.TransactionalStorage}. They are written
 * in Lua here, because Redis runs a script without interruption and that replaces the lock.
 *
 * <p>Redis deletes old keys by itself, so this storage needs no cleanup. If the counts must survive a
 * restart, turn on persistence and set {@code maxmemory-policy} to {@code noeviction}.
 */
public final class RedisStorage implements Storage {

    private static final RedisScript RESERVE = script("reserve.lua");
    private static final RedisScript COMMIT = script("commit.lua");
    private static final RedisScript RELEASE = script("release.lua");
    private static final RedisScript UPDATE = script("update.lua");
    private static final RedisScript READ = script("read.lua");

    private static final String ADMITTED = "1";

    private final RedisScripting redis;
    private final String keyPrefix;

    public RedisStorage(RedisScripting redis) {
        this(redis, "borrelguard");
    }

    /** @param keyPrefix the start of every key, for applications that share one Redis */
    public RedisStorage(RedisScripting redis, String keyPrefix) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix");
    }

    @Override
    public ReserveResult reserve(ReserveCommand command) {
        List<String> args = new ArrayList<>();
        addTicket(args, command);
        command.charges().forEach(charge -> addCharge(args, charge));

        List<String> reply = run(RESERVE, command.consumer(), command.now(), args);
        if (reply.get(0).equals(ADMITTED)) {
            return ReserveResult.admitted();
        }
        int luaIndex = Integer.parseInt(reply.get(1));
        Charge refused = command.charges().get(luaIndex - 1);
        return ReserveResult.refused(refused, Long.parseLong(reply.get(2)), Long.parseLong(reply.get(3)));
    }

    @Override
    public void commit(String consumer, String reservationId, Map<String, Long> actualAmounts) {
        List<String> args = new ArrayList<>(List.of(reservationId));
        actualAmounts.forEach((limit, amount) -> args.addAll(List.of(limit, amount.toString())));
        run(COMMIT, consumer, Instant.EPOCH, args);
    }

    @Override
    public void release(String consumer, String reservationId) {
        run(RELEASE, consumer, Instant.EPOCH, List.of(reservationId));
    }

    @Override
    public void update(String consumer, List<CounterUpdate> updates) {
        List<String> args = new ArrayList<>();
        for (CounterUpdate update : updates) {
            args.add(update.counter().limit());
            args.add(millis(update.counter().windowStart()));
            args.add(update.mode().name());
            args.add(Long.toString(update.amount()));
            args.add(millis(update.keepUntil()));
        }
        run(UPDATE, consumer, Instant.EPOCH, args);
    }

    @Override
    public List<Long> read(String consumer, List<Counter> counters, Instant now) {
        List<String> args = new ArrayList<>();
        for (Counter counter : counters) {
            args.add(counter.limit());
            args.add(millis(counter.windowStart()));
        }
        return run(READ, consumer, now, args).stream().map(Long::valueOf).toList();
    }

    private static void addTicket(List<String> args, ReserveCommand command) {
        if (command.ticket().isEmpty()) {
            args.addAll(List.of("", "0", "0", "0", ""));
            return;
        }
        ReservationTicket ticket = command.ticket().get();
        args.add(ticket.id());
        args.add(millis(ticket.expiresAt()));
        args.add(millis(ticket.forgetAt()));
        args.add(ticket.replayable() ? "1" : "0");
        args.add((ticket.committed() ? State.COMMITTED : State.OPEN).name());
    }

    private static void addCharge(List<String> args, Charge charge) {
        args.add(charge.limitName());
        args.add(millis(charge.window().start()));
        args.add(Long.toString(charge.amount()));
        args.add(Long.toString(charge.limit()));
        args.add(charge.policy().name());
        args.add(millis(charge.window().keepUntil()));
        args.add(Double.toString(charge.window().previousWeight()));
        args.add(charge.previousCounter().map(counter -> millis(counter.windowStart())).orElse("0"));
    }

    private List<String> run(RedisScript script, String consumer, Instant now, List<String> args) {
        String consumerPrefix = keyPrefix + ":{" + URLEncoder.encode(consumer, StandardCharsets.UTF_8) + "}";

        List<String> allArgs = new ArrayList<>(List.of(consumerPrefix, millis(now)));
        allArgs.addAll(args);
        return script.run(redis, List.of(consumerPrefix + ":refunds"), allArgs);
    }

    private static String millis(Instant instant) {
        return Long.toString(instant.toEpochMilli());
    }

    private static RedisScript script(String file) {
        return RedisScript.load(RedisStorage.class, "common.lua", file);
    }
}
