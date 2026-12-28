package io.borrelguard.storage.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.borrelguard.storage.Storage;
import io.borrelguard.storage.StorageContract;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.RedisClusterClient;

@Testcontainers(disabledWithoutDocker = true)
class RedisClusterStorageTest extends StorageContract {

    private static final List<Integer> PORTS = List.of(7000, 7001, 7002);

    @Container
    static final GenericContainer<?> CLUSTER = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(7000, 7001, 7002)
            .withCommand("sh", "-c", """
                    for port in 7000 7001 7002; do
                      redis-server --port $port --cluster-enabled yes --cluster-config-file $port.conf \
                        --cluster-announce-ip 127.0.0.1 --save '' --protected-mode no &
                    done
                    wait""")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 3));

    static RedisClusterClient jedis;

    @BeforeAll
    static void connect() throws Exception {
        redisCli("--cluster create 127.0.0.1:7000 127.0.0.1:7001 127.0.0.1:7002 --cluster-yes");
        for (int port : PORTS) {
            redisCli("-p " + port + " config set cluster-announce-port " + CLUSTER.getMappedPort(port));
        }
        for (int port : PORTS) {
            waitUntilNodeKnowsAllMappedPorts(port);
        }
        jedis = RedisClusterClient.create(new HostAndPort("127.0.0.1", CLUSTER.getMappedPort(7000)));
        assertThat(jedis.getClusterNodes()).hasSize(3);
    }

    @AfterAll
    static void disconnect() {
        if (jedis != null) {
            jedis.close();
        }
    }

    @Override
    protected Storage storage() {
        return Storage.redis(jedis::eval);
    }

    private static void waitUntilNodeKnowsAllMappedPorts(int port) throws Exception {
        for (int attempt = 0; attempt < 100; attempt++) {
            String nodes = redisCli("-p " + port + " cluster nodes");
            boolean ready = redisCli("-p " + port + " cluster info").contains("cluster_state:ok")
                    && PORTS.stream().allMatch(node -> nodes.contains(":" + CLUSTER.getMappedPort(node) + "@"));
            if (ready) {
                return;
            }
            Thread.sleep(200);
        }
        throw new IllegalStateException("The cluster did not become ready");
    }

    private static String redisCli(String arguments) throws Exception {
        ExecResult result = CLUSTER.execInContainer("sh", "-c", "redis-cli " + arguments);
        assertThat(result.getExitCode()).as(result.toString()).isZero();
        return result.getStdout();
    }
}
