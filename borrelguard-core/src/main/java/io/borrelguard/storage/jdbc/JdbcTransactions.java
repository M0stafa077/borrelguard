package io.borrelguard.storage.jdbc;

import io.borrelguard.exception.StorageException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.function.Function;
import javax.sql.DataSource;

final class JdbcTransactions {

    private static final int MAX_ATTEMPTS = 5;
    private static final Set<String> DEADLOCK_CLASSES = Set.of("40", "61");

    private final DataSource dataSource;
    private final int isolationLevel;

    JdbcTransactions(DataSource dataSource, int isolationLevel) {
        this.dataSource = dataSource;
        this.isolationLevel = isolationLevel;
    }

    <R> R run(Function<JdbcSession, R> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return runOnce(work);
            } catch (StorageException e) {
                if (attempt == MAX_ATTEMPTS || !isDeadlock(e)) {
                    throw e;
                }
                pauseBeforeRetry(attempt, e);
            }
        }
    }

    private <R> R runOnce(Function<JdbcSession, R> work) {
        try (Connection connection = dataSource.getConnection()) {
            boolean originalAutoCommit = connection.getAutoCommit();
            int originalIsolation = connection.getTransactionIsolation();
            try {
                if (originalIsolation != isolationLevel) {
                    connection.setTransactionIsolation(isolationLevel);
                }
                connection.setAutoCommit(false);
                R result = work.apply(new JdbcSession(connection));
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException | Error e) {
                rollback(connection, e);
                throw e;
            } finally {
                restore(connection, originalAutoCommit, originalIsolation);
            }
        } catch (SQLException e) {
            throw new StorageException("The database transaction failed", e);
        }
    }

    private static void rollback(Connection connection, Throwable reason) {
        try {
            connection.rollback();
        } catch (SQLException e) {
            reason.addSuppressed(e);
        }
    }

    private void restore(Connection connection, boolean autoCommit, int isolation) {
        try {
            connection.setAutoCommit(autoCommit);
            if (isolation != isolationLevel) {
                connection.setTransactionIsolation(isolation);
            }
        } catch (SQLException ignored) {
        }
    }

    private static boolean isDeadlock(StorageException e) {
        return e.getCause() instanceof SQLException cause
                && cause.getSQLState() != null
                && cause.getSQLState().length() >= 2
                && DEADLOCK_CLASSES.contains(cause.getSQLState().substring(0, 2));
    }

    private static void pauseBeforeRetry(int attempt, StorageException reason) {
        try {
            Thread.sleep(10L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw reason;
        }
    }
}
