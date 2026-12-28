package io.borrelguard.storage.jdbc;

import com.zaxxer.hikari.HikariConfig;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;

class SqliteStorageTest extends JdbcStorageContract {

    @TempDir
    static Path folder;

    @Override
    protected void configure(HikariConfig config) {
        config.setJdbcUrl("jdbc:sqlite:" + folder.resolve("borrelguard.db"));
        config.addDataSourceProperty("journal_mode", "WAL");
        config.addDataSourceProperty("busy_timeout", "30000");
    }

    @Override
    protected SqlDialect expectedDialect() {
        return SqlDialect.SQLITE;
    }
}
