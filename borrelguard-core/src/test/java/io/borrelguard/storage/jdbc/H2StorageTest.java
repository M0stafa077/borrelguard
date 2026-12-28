package io.borrelguard.storage.jdbc;

import com.zaxxer.hikari.HikariConfig;

class H2StorageTest extends JdbcStorageContract {

    @Override
    protected void configure(HikariConfig config) {
        config.setJdbcUrl("jdbc:h2:mem:borrelguard;LOCK_TIMEOUT=10000");
    }

    @Override
    protected SqlDialect expectedDialect() {
        return SqlDialect.H2;
    }
}
