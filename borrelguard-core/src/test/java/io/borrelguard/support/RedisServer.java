package io.borrelguard.support;

import org.testcontainers.containers.GenericContainer;

public final class RedisServer extends GenericContainer<RedisServer> {

    public RedisServer() {
        super(System.getProperty("redis.image", "redis:8-alpine"));
        withExposedPorts(6379);
    }

    public String url() {
        return "redis://" + getHost() + ":" + getMappedPort(6379);
    }
}
