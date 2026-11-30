package com.mos.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 应用健康检查接口，探测 MySQL 与 Redis 连通性
 */
@Slf4j
@RestController
@RequestMapping("/health")
public class HealthController {

    private static final String UP = "up";
    private static final String DOWN = "down";

    private final ObjectProvider<JdbcTemplate> jdbcTemplateProvider;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    public HealthController(
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.jdbcTemplateProvider = jdbcTemplateProvider;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    @GetMapping
    public BaseResponse<HealthStatus> check() {
        String dbStatus = checkDatabase();
        String redisStatus = checkRedis();
        String status = UP.equals(dbStatus) && UP.equals(redisStatus) ? UP : "degraded";
        return ResultUtils.success(new HealthStatus(status, dbStatus, redisStatus));
    }

    private String checkDatabase() {
        JdbcTemplate jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
        if (jdbcTemplate == null) {
            return DOWN;
        }
        try {
            Integer result = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            return Integer.valueOf(1).equals(result) ? UP : DOWN;
        } catch (Exception e) {
            log.warn("Database health check failed: {}", e.getMessage());
            return DOWN;
        }
    }

    private String checkRedis() {
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            return DOWN;
        }
        try {
            String pong = redisTemplate.execute((RedisCallback<String>) connection -> connection.ping());
            return "PONG".equalsIgnoreCase(pong) ? UP : DOWN;
        } catch (Exception e) {
            log.warn("Redis health check failed: {}", e.getMessage());
            return DOWN;
        }
    }

    /**
     * 健康检查响应载荷
     */
    public record HealthStatus(String status, String db, String redis) {
    }
}
