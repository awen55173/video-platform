package com.mos.user.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.TimeConstants;
import com.mos.security.CurrentUser;
import com.mos.user.model.vo.DailyOnlineRewardVO;
import com.mos.user.repository.UserStatsMapper;
import com.mos.user.service.impl.DailyOnlineRewardServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class DailyOnlineRewardIntegrationTest {

    @Autowired
    private UserStatsMapper userStatsMapper;

    @Autowired
    private DailyOnlineRewardService dailyOnlineRewardService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTableAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS user_stats (
                    user_id                 BIGINT       NOT NULL PRIMARY KEY,
                    followers               BIGINT       NOT NULL DEFAULT 0,
                    following               BIGINT       NOT NULL DEFAULT 0,
                    video_count             BIGINT       NOT NULL DEFAULT 0,
                    coin_count              BIGINT       NOT NULL DEFAULT 0,
                    last_online_reward_date DATE,
                    create_time             TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time             TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete               TINYINT      NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("DELETE FROM user_stats");
        jdbcTemplate.update(
                "INSERT INTO user_stats (user_id, coin_count, last_online_reward_date, is_delete) VALUES (?, ?, NULL, 0)",
                1001L, 10L);
        jdbcTemplate.update(
                "INSERT INTO user_stats (user_id, coin_count, last_online_reward_date, is_delete) VALUES (?, ?, NULL, 0)",
                1002L, 0L);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void awardsOncePerBusinessDayAcrossShanghaiMidnightUsingInjectableClock() {
        // 2026-12-05T15:59:00Z == 2026-12-05 23:59:00 Asia/Shanghai
        MutableClock clock = new MutableClock(Instant.parse("2026-12-05T15:59:00Z"), TimeConstants.BUSINESS_ZONE);
        DailyOnlineRewardService clockRewardService = new DailyOnlineRewardServiceImpl(userStatsMapper, clock);
        authenticateAs(1001L);

        // 当日首次领取成功
        DailyOnlineRewardVO day1First = clockRewardService.claimDailyReward();
        assertTrue(day1First.isAwarded());
        assertEquals(1, day1First.getRewardCoins());
        assertEquals(LocalDate.of(2026, 12, 5), day1First.getRewardDate());
        assertEquals(11L, day1First.getCoinCount());

        // 同一业务日内 30 秒后再次领取被幂等忽略
        clock.setInstant(Instant.parse("2026-12-05T15:59:30Z"));
        DailyOnlineRewardVO day1Second = clockRewardService.claimDailyReward();
        assertFalse(day1Second.isAwarded());
        assertEquals(0, day1Second.getRewardCoins());
        assertEquals(LocalDate.of(2026, 12, 5), day1Second.getRewardDate());
        assertEquals(11L, day1Second.getCoinCount());

        // 跨过东八区零点（UTC 仍为 2026-12-05T16:00:05Z，东八区已进入 2026-12-06 00:00:05）-> 立即允许次日领取
        clock.setInstant(Instant.parse("2026-12-05T16:00:05Z"));
        DailyOnlineRewardVO day2First = clockRewardService.claimDailyReward();
        assertTrue(day2First.isAwarded());
        assertEquals(1, day2First.getRewardCoins());
        assertEquals(LocalDate.of(2026, 12, 6), day2First.getRewardDate());
        assertEquals(12L, day2First.getCoinCount());
    }

    @Test
    void concurrentTenClaimsOnSameDayAwardOnlyOneCoin() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch ready = new CountDownLatch(10);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<DailyOnlineRewardVO>> futures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                Callable<DailyOnlineRewardVO> task = () -> {
                    authenticateAs(1002L);
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        return dailyOnlineRewardService.claimDailyReward();
                    } finally {
                        RequestContextHolder.resetRequestAttributes();
                    }
                };
                futures.add(pool.submit(task));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int awardedCount = 0;
            int totalRewardCoins = 0;
            for (Future<DailyOnlineRewardVO> future : futures) {
                DailyOnlineRewardVO vo = future.get(10, TimeUnit.SECONDS);
                if (vo.isAwarded()) {
                    awardedCount++;
                }
                totalRewardCoins += vo.getRewardCoins();
            }

            assertEquals(1, awardedCount);
            assertEquals(1, totalRewardCoins);
            Long finalCoins = jdbcTemplate.queryForObject(
                    "SELECT coin_count FROM user_stats WHERE user_id = 1002", Long.class);
            assertEquals(1L, finalCoins);
        } finally {
            pool.shutdownNow();
        }
    }

    private static void authenticateAs(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> instant;
        private final ZoneId zone;

        private MutableClock(Instant initial, ZoneId zone) {
            this.instant = new AtomicReference<>(initial);
            this.zone = zone;
        }

        void setInstant(Instant next) {
            this.instant.set(next);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId targetZone) {
            return new Clock() {
                @Override
                public ZoneId getZone() {
                    return targetZone;
                }

                @Override
                public Clock withZone(ZoneId z) {
                    return MutableClock.this.withZone(z);
                }

                @Override
                public Instant instant() {
                    return MutableClock.this.instant();
                }
            };
        }

        @Override
        public Instant instant() {
            return instant.get();
        }
    }
}
