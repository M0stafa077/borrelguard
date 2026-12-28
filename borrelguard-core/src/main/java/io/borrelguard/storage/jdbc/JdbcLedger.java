package io.borrelguard.storage.jdbc;

import io.borrelguard.storage.Ledger;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.StoredReservation;
import io.borrelguard.storage.model.StoredReservation.State;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

final class JdbcLedger implements Ledger {

    private final JdbcSession session;
    private final JdbcSchema schema;
    private final String consumer;

    JdbcLedger(JdbcSession session, JdbcSchema schema, String consumer) {
        this.session = session;
        this.schema = schema;
        this.consumer = consumer;
    }

    @Override
    public long readCounter(Counter counter) {
        String sql = "SELECT used FROM " + schema.counters
                + " WHERE consumer = ? AND limit_name = ? AND window_start = ?";
        return session.query(sql, row -> row.getLong("used"),
                        consumer, counter.limit(), counter.windowStart().toEpochMilli())
                .stream()
                .findFirst()
                .orElse(0L);
    }

    @Override
    public void writeCounter(Counter counter, long amount, Instant keepUntil) {
        long deleteAfter = amount == 0 ? 0 : keepUntil.toEpochMilli();
        long windowStart = counter.windowStart().toEpochMilli();

        int updated = session.update("UPDATE " + schema.counters + " SET used = ?, keep_until = ?"
                        + " WHERE consumer = ? AND limit_name = ? AND window_start = ?",
                amount, deleteAfter, consumer, counter.limit(), windowStart);
        if (updated == 0 && amount != 0) {
            session.update("INSERT INTO " + schema.counters
                            + " (consumer, limit_name, window_start, used, keep_until) VALUES (?, ?, ?, ?, ?)",
                    consumer, counter.limit(), windowStart, amount, deleteAfter);
        }
    }

    @Override
    public Optional<StoredReservation> findReservation(String id) {
        String sql = "SELECT * FROM " + schema.reservations + " WHERE consumer = ? AND id = ?";
        return session.query(sql, JdbcLedger::readReservation, consumer, id).stream().findFirst();
    }

    @Override
    public List<StoredReservation> findReservationsToRefund(Instant now) {
        String sql = "SELECT * FROM " + schema.reservations + " WHERE consumer = ? AND refund_at <= ?";
        return session.query(sql, JdbcLedger::readReservation, consumer, now.toEpochMilli());
    }

    @Override
    public void saveReservation(StoredReservation reservation) {
        deleteReservation(reservation.id());
        session.update("INSERT INTO " + schema.reservations
                        + " (consumer, id, state, expires_at, forget_at, refund_at, replayable, charges)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                consumer,
                reservation.id(),
                reservation.state(),
                reservation.expiresAt().toEpochMilli(),
                reservation.forgetAt().toEpochMilli(),
                reservation.refundAt().map(Instant::toEpochMilli).orElse(null),
                reservation.replayable() ? 1L : 0L,
                ChargeCodec.encode(reservation.charges()));
    }

    @Override
    public void deleteReservation(String id) {
        session.update("DELETE FROM " + schema.reservations + " WHERE consumer = ? AND id = ?", consumer, id);
    }

    private static StoredReservation readReservation(ResultSet row) throws SQLException {
        return new StoredReservation(
                row.getString("id"),
                State.valueOf(row.getString("state")),
                Instant.ofEpochMilli(row.getLong("expires_at")),
                Instant.ofEpochMilli(row.getLong("forget_at")),
                row.getLong("replayable") == 1,
                ChargeCodec.decode(row.getString("charges")));
    }
}
