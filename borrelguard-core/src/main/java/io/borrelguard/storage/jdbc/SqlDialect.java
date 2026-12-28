package io.borrelguard.storage.jdbc;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

/**
 * What differs from one SQL database to the next. All queries are standard SQL, so this is only about
 * column types and isolation levels.
 *
 * <p>For a database that isn't listed, create your own and pass it to
 * {@link JdbcStorage.Builder#dialect(SqlDialect)}.
 *
 * @param name           the name of the database
 * @param textType       the type of a text column, with {@code %d} for its length. The comparison must
 *                       be case-sensitive. Otherwise the consumers "Ann" and "ann" share their usage
 * @param numberType     the type of a 64-bit whole number
 * @param isolationLevel the isolation level, from the constants in {@link Connection}. A statement must
 *                       see what other transactions committed while it waited for a lock
 */
public record SqlDialect(String name, String textType, String numberType, int isolationLevel) {

    public static final SqlDialect POSTGRES = readCommitted("PostgreSQL", "VARCHAR(%d)", "BIGINT");

    public static final SqlDialect MYSQL =
            readCommitted("MySQL", "VARCHAR(%d) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin", "BIGINT");

    public static final SqlDialect MARIADB =
            readCommitted("MariaDB", "VARCHAR(%d) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin", "BIGINT");

    public static final SqlDialect SQL_SERVER =
            readCommitted("Microsoft SQL Server", "NVARCHAR(%d) COLLATE Latin1_General_100_BIN2", "BIGINT");

    public static final SqlDialect ORACLE = readCommitted("Oracle", "VARCHAR2(%d CHAR)", "NUMBER(19)");

    public static final SqlDialect H2 = readCommitted("H2", "VARCHAR(%d)", "BIGINT");

    /** SQLite allows one writer at a time, and that is its only useful isolation level. */
    public static final SqlDialect SQLITE =
            new SqlDialect("SQLite", "VARCHAR(%d)", "BIGINT", Connection.TRANSACTION_SERIALIZABLE);

    private static final List<SqlDialect> KNOWN =
            List.of(POSTGRES, MYSQL, MARIADB, SQL_SERVER, ORACLE, H2, SQLITE);

    public SqlDialect {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(textType, "textType");
        Objects.requireNonNull(numberType, "numberType");
    }

    private static SqlDialect readCommitted(String name, String textType, String numberType) {
        return new SqlDialect(name, textType, numberType, Connection.TRANSACTION_READ_COMMITTED);
    }

    static SqlDialect detect(Connection connection) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        String product = metaData.getDatabaseProductName();

        if (metaData.getDatabaseProductVersion().contains("MariaDB")) {
            return MARIADB;
        }
        return KNOWN.stream()
                .filter(dialect -> dialect.name().equalsIgnoreCase(product))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("borrelguard doesn't know the database '"
                        + product + "'. Pass your own SqlDialect to JdbcStorage.builder(dataSource).dialect(...)"));
    }

    String text(int length) {
        return textType.formatted(length);
    }
}
