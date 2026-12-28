package io.borrelguard.spring;

import io.borrelguard.storage.redis.RedisScripting;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** Connects borrelguard to the Redis client of the application. It is used only if a property asks for it. */
@AutoConfiguration(
        afterName = {
            "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"
        })
@ConditionalOnClass(StringRedisTemplate.class)
public class RedisScriptingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(StringRedisTemplate.class)
    RedisScripting borrelguardRedisScripting(StringRedisTemplate redis) {
        return (script, keys, args) -> redis.execute(RedisScript.of(script, List.class), keys, args.toArray());
    }
}
