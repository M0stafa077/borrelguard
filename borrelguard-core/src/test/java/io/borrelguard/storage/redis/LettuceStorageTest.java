package io.borrelguard.storage.redis;

import io.borrelguard.storage.Storage;
import io.borrelguard.storage.StorageContract;
import io.borrelguard.support.RedisServer;
import io.lettuce.core.RedisClient;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class LettuceStorageTest extends StorageContract {

    @Container
    static final RedisServer SERVER = new RedisServer();

    static RedisClient client;
    static RedisCommands<String, String> lettuce;

    @BeforeAll
    static void connect() {
        client = RedisClient.create(SERVER.url());
        lettuce = client.connect().sync();
    }

    @AfterAll
    static void disconnect() {
        client.shutdown();
    }

    @Override
    protected Storage storage() {
        return Storage.redis((script, keys, args) -> lettuce.eval(script, ScriptOutputType.MULTI,
                keys.toArray(String[]::new), args.toArray(String[]::new)));
    }
}
