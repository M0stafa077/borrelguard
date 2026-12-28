package io.borrelguard.storage.redis;

import io.borrelguard.exception.StorageException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** A Lua script from the resources of this library. */
public final class RedisScript {

    private final String name;
    private final String text;

    private RedisScript(String name, String text) {
        this.name = name;
        this.text = text;
    }

    /**
     * Loads one script from several files, which are joined in the given order.
     *
     * @param owner the class next to which the files are stored
     */
    public static RedisScript load(Class<?> owner, String... files) {
        StringBuilder text = new StringBuilder();
        for (String file : files) {
            text.append(readFile(owner, file)).append('\n');
        }
        return new RedisScript(files[files.length - 1], text.toString());
    }

    /**
     * Runs the script and returns its reply as texts, because each Redis client returns other types.
     *
     * @throws StorageException if Redis or the client fails
     */
    public List<String> run(RedisScripting redis, List<String> keys, List<String> args) {
        Object reply;
        try {
            reply = redis.eval(text, keys, args);
        } catch (RuntimeException e) {
            throw new StorageException("Redis could not run " + name, e);
        }
        if (reply instanceof List<?> list) {
            return list.stream().map(RedisScript::toText).toList();
        }
        throw new StorageException("Expected a list as the reply of " + name + ", but got: " + reply, null);
    }

    private static String toText(Object element) {
        return element instanceof byte[] bytes
                ? new String(bytes, StandardCharsets.UTF_8)
                : String.valueOf(element);
    }

    private static String readFile(Class<?> owner, String file) {
        try (InputStream stream = owner.getResourceAsStream(file)) {
            if (stream == null) {
                throw new IllegalStateException("The library is incomplete. Missing file: " + file);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
