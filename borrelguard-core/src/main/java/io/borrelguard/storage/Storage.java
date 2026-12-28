package io.borrelguard.storage;

import io.borrelguard.exception.StorageException;
import io.borrelguard.storage.jdbc.JdbcStorage;
import io.borrelguard.storage.jdbc.SqlDialect;
import io.borrelguard.storage.memory.MemoryStorage;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import io.borrelguard.storage.model.ReserveCommand;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.storage.redis.RedisScripting;
import io.borrelguard.storage.redis.RedisStorage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/**
 * Where usage is counted. Pick one with a factory method:
 *
 * <pre>{@code
 * Storage.postgres(dataSource);
 * Storage.mysql(dataSource);
 * Storage.redis(jedis::eval);
 * Storage.inMemory();
 * }</pre>
 *
 * <p><strong>To support another database,</strong> extend {@link TransactionalStorage}. It contains all
 * the rules, so you only read and write rows. Implement this interface directly only when the database
 * must run the rules itself, as Redis does.
 *
 * <p>Implementations must be safe for use by many threads. They report technical problems with a
 * {@link StorageException}.
 */
public interface Storage {

    /** Checks all charges and adds them in one atomic step. If one doesn't fit, nothing is added. */
    ReserveResult reserve(ReserveCommand command);

    /**
     * Replaces the reserved amounts with the real ones. Does nothing if the reservation was already
     * committed or is no longer known.
     *
     * @param actualAmounts the real amount for each limit name. A limit that is missing keeps its amount
     */
    void commit(String consumer, String reservationId, Map<String, Long> actualAmounts);

    /** Gives back everything that was reserved. Does nothing if the reservation is already finished. */
    void release(String consumer, String reservationId);

    /** Changes counters without checking limits. */
    void update(String consumer, List<CounterUpdate> updates);

    /** Reads the counters, in the order in which they are given. An unknown counter is 0. */
    List<Long> read(String consumer, List<Counter> counters, Instant now);

    /** Deletes what is no longer needed. The quota manager calls this from time to time. */
    default void cleanUp(Instant now) {}

    /** Counts in the memory of this process. For tests, and for applications with one instance. */
    static Storage inMemory() {
        return new MemoryStorage();
    }

    /** Counts in Redis, through the Redis client that you already use. See {@link RedisScripting}. */
    static Storage redis(RedisScripting redis) {
        return new RedisStorage(redis);
    }

    /** Counts in a SQL database, and finds out by itself which database it is. */
    static Storage jdbc(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).build();
    }

    static Storage postgres(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).dialect(SqlDialect.POSTGRES).build();
    }

    static Storage mysql(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).dialect(SqlDialect.MYSQL).build();
    }

    static Storage mariadb(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).dialect(SqlDialect.MARIADB).build();
    }

    static Storage sqlServer(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).dialect(SqlDialect.SQL_SERVER).build();
    }

    static Storage oracle(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).dialect(SqlDialect.ORACLE).build();
    }

    static Storage h2(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).dialect(SqlDialect.H2).build();
    }

    static Storage sqlite(DataSource dataSource) {
        return JdbcStorage.builder(dataSource).dialect(SqlDialect.SQLITE).build();
    }
}
