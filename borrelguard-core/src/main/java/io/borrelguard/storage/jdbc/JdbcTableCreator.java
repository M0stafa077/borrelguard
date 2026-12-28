package io.borrelguard.storage.jdbc;

import io.borrelguard.exception.StorageException;
import io.borrelguard.storage.jdbc.JdbcSchema.Table;
import java.util.List;

final class JdbcTableCreator {

    private final JdbcTransactions transactions;

    JdbcTableCreator(JdbcTransactions transactions) {
        this.transactions = transactions;
    }

    void createMissing(List<Table> tables) {
        for (Table table : tables) {
            if (!exists(table)) {
                create(table);
            }
        }
    }

    private boolean exists(Table table) {
        try {
            String sql = "SELECT consumer FROM " + table.name() + " WHERE 1 = 0";
            transactions.run(session -> session.query(sql, row -> row));
            return true;
        } catch (StorageException e) {
            return false;
        }
    }

    private void create(Table table) {
        try {
            transactions.run(session -> {
                table.statements().forEach(session::update);
                return true;
            });
        } catch (StorageException e) {
            if (!exists(table)) {
                throw new StorageException("Could not create the table " + table.name(), e.getCause());
            }
        }
    }
}
