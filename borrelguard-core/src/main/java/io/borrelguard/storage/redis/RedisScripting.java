package io.borrelguard.storage.redis;

import java.util.List;

/**
 * Runs a Lua script on Redis. This one method is all that borrelguard needs from a Redis client, so you
 * can use the client that you already have.
 *
 * <pre>{@code
 * // Jedis
 * Storage.redis(jedis::eval);
 *
 * // Lettuce
 * Storage.redis((script, keys, args) -> lettuce.eval(script, ScriptOutputType.MULTI,
 *         keys.toArray(String[]::new), args.toArray(String[]::new)));
 *
 * // Spring Data Redis
 * Storage.redis((script, keys, args) -> stringRedisTemplate.execute(
 *         RedisScript.of(script, List.class), keys, args.toArray()));
 * }</pre>
 */
@FunctionalInterface
public interface RedisScripting {

    /**
     * Runs the Redis command {@code EVAL}.
     *
     * @return the reply of the script, which is always a list. Its elements may be numbers, strings or
     *     byte arrays
     */
    Object eval(String script, List<String> keys, List<String> args);
}
