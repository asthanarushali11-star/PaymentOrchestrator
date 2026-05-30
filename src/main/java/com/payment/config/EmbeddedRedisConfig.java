package com.payment.config;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import redis.embedded.RedisServer;

import java.io.IOException;

/**
 * Starts an embedded Redis server for the {@code default} (dev) profile.
 *
 * <p>In a real environment (staging / production), remove this bean and point
 * {@code spring.data.redis.host} to your managed Redis cluster.
 */
@Slf4j
@Configuration
@Profile("!test & !production")
public class EmbeddedRedisConfig {

    @Value("${spring.data.redis.port:6379}")
    private int redisPort;

    private RedisServer redisServer;

    @PostConstruct
    public void startRedis() throws IOException {
        try {
            redisServer = new RedisServer(redisPort);
            redisServer.start();
            log.info("Embedded Redis started on port {}", redisPort);
        } catch (Exception e) {
            log.warn("Could not start embedded Redis (port {} may already be in use): {}", redisPort, e.getMessage());
            // Allow startup to continue — an external Redis may already be running
        }
    }

    @PreDestroy
    public void stopRedis() {
        if (redisServer != null && redisServer.isActive()) {
            redisServer.stop();
            log.info("Embedded Redis stopped");
        }
    }
}
