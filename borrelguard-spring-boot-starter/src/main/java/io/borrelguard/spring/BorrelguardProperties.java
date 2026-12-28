package io.borrelguard.spring;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The settings under {@code borrelguard} in {@code application.yml}.
 *
 * @param storage            where to count
 * @param cache              where to remember refusals, to keep blocked consumers away from the storage
 * @param cacheRefusalsFor   how long the cache may repeat a refusal
 * @param rememberRequestsFor how long a request key protects against counting twice
 * @param cleanUpEvery       how often to delete old rows
 * @param jdbc               settings for the SQL storage
 */
@ConfigurationProperties("borrelguard")
public record BorrelguardProperties(
        @DefaultValue("auto") StorageType storage,
        @DefaultValue("none") CacheType cache,
        @DefaultValue("5s") Duration cacheRefusalsFor,
        @DefaultValue("1d") Duration rememberRequestsFor,
        @DefaultValue("10m") Duration cleanUpEvery,
        @DefaultValue Jdbc jdbc) {

    /** Where to count. */
    public enum StorageType {
        /** Uses the database of the application if it has one, and the memory of the process otherwise. */
        AUTO,
        /** Uses the {@code DataSource} of the application. */
        JDBC,
        /** Uses the Redis connection of the application. */
        REDIS,
        /** Counts in the memory of this process. */
        MEMORY
    }

    /** Where to remember refusals. */
    public enum CacheType {
        NONE,
        MEMORY,
        REDIS
    }

    /**
     * Settings for the SQL storage.
     *
     * @param tablePrefix  the start of every table name, optionally with a schema
     * @param createTables whether to create missing tables when the application starts
     */
    public record Jdbc(
            @DefaultValue("borrelguard_") String tablePrefix, @DefaultValue("true") boolean createTables) {}
}
