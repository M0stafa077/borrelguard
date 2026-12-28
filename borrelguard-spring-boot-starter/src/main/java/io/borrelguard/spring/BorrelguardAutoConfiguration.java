package io.borrelguard.spring;

import io.borrelguard.LimitListener;
import io.borrelguard.QuotaManager;
import io.borrelguard.cache.Cache;
import io.borrelguard.limit.Resource;
import io.borrelguard.spring.BorrelguardProperties.CacheType;
import io.borrelguard.spring.BorrelguardProperties.StorageType;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.jdbc.JdbcStorage;
import io.borrelguard.storage.redis.RedisScripting;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Creates a {@link QuotaManager} that knows every {@link Resource} bean and every {@link LimitListener}
 * bean. Define your own {@link Storage}, {@link Cache} or {@link QuotaManager} bean to replace a part.
 */
@AutoConfiguration(
        after = RedisScriptingAutoConfiguration.class,
        afterName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration"
        })
@EnableConfigurationProperties(BorrelguardProperties.class)
public class BorrelguardAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Storage borrelguardStorage(
            BorrelguardProperties properties,
            ObjectProvider<DataSource> dataSource,
            ObjectProvider<RedisScripting> redis) {
        StorageType type = properties.storage();
        if (type == StorageType.AUTO) {
            type = dataSource.getIfAvailable() == null ? StorageType.MEMORY : StorageType.JDBC;
        }
        return switch (type) {
            case JDBC -> jdbcStorage(dataSource.getObject(), properties.jdbc());
            case REDIS -> Storage.redis(redis.getObject());
            case MEMORY, AUTO -> Storage.inMemory();
        };
    }

    @Bean
    @ConditionalOnMissingBean
    QuotaManager quotaManager(
            BorrelguardProperties properties,
            Storage storage,
            ObjectProvider<Cache> cache,
            ObjectProvider<RedisScripting> redis,
            ObjectProvider<Resource> resources,
            ObjectProvider<LimitListener> listeners) {
        QuotaManager.Builder builder = QuotaManager.builder()
                .storage(storage)
                .cacheRefusalsFor(properties.cacheRefusalsFor())
                .rememberRequestsFor(properties.rememberRequestsFor())
                .cleanUpEvery(properties.cleanUpEvery());
        listeners.orderedStream().forEach(builder::listener);

        Cache usedCache = cache.getIfAvailable(() -> createCache(properties.cache(), redis));
        if (usedCache != null) {
            builder.cache(usedCache);
        }

        QuotaManager manager = builder.build();
        resources.orderedStream().forEach(manager::define);
        return manager;
    }

    private static Storage jdbcStorage(DataSource dataSource, BorrelguardProperties.Jdbc settings) {
        return JdbcStorage.builder(dataSource)
                .tablePrefix(settings.tablePrefix())
                .createTables(settings.createTables())
                .build();
    }

    private static Cache createCache(CacheType type, ObjectProvider<RedisScripting> redis) {
        return switch (type) {
            case NONE -> null;
            case MEMORY -> Cache.inMemory();
            case REDIS -> Cache.redis(redis.getObject());
        };
    }
}
