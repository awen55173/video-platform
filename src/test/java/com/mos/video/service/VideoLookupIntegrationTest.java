package com.mos.video.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.video.model.entity.Video;
import com.mos.video.model.enums.VideoStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@IntegrationTest
class VideoLookupIntegrationTest {

    @Autowired
    private VideoLookup videoLookup;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpSchemaAndRows() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS video (
                    video_id    BIGINT        NOT NULL PRIMARY KEY,
                    user_id     BIGINT        NOT NULL,
                    category_id INT           NOT NULL DEFAULT 0,
                    title       VARCHAR(255)  NOT NULL DEFAULT '',
                    cover_url   VARCHAR(2048) NOT NULL DEFAULT '',
                    file_url    VARCHAR(2048) NOT NULL DEFAULT '',
                    type        TINYINT       NOT NULL DEFAULT 0,
                    duration    DOUBLE        NOT NULL DEFAULT 0,
                    tags        VARCHAR(2048) NOT NULL DEFAULT '[]',
                    description VARCHAR(4096) NOT NULL DEFAULT '',
                    status      TINYINT       NOT NULL DEFAULT 0,
                    create_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete   TINYINT       NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (?, ?, ?, ?, ?, ?)
                """, 300001L, 100001L, 1, "已发布视频", VideoStatus.PUBLISHED.getCode(), 0);
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (?, ?, ?, ?, ?, ?)
                """, 300002L, 100001L, 1, "待审核视频", VideoStatus.PENDING_REVIEW.getCode(), 0);
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (?, ?, ?, ?, ?, ?)
                """, 300003L, 100001L, 1, "已下架视频", VideoStatus.OFFLINE.getCode(), 0);
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (?, ?, ?, ?, ?, ?)
                """, 300004L, 100001L, 1, "已逻辑删除视频", VideoStatus.PUBLISHED.getCode(), 1);
    }

    @Test
    void requireExistsRespectsLogicalDelete() {
        assertEquals(300001L, videoLookup.requireExists(300001L).getVideoId());
        assertEquals(300002L, videoLookup.requireExists(300002L).getVideoId());
        assertEquals(300003L, videoLookup.requireExists(300003L).getVideoId());

        BusinessException deleted = assertThrows(BusinessException.class, () -> videoLookup.requireExists(300004L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), deleted.getCode());

        BusinessException missing = assertThrows(BusinessException.class, () -> videoLookup.requireExists(999999L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), missing.getCode());
    }

    @Test
    void requirePublishedAllowsOnlyPublishedAndActiveVideo() {
        Video published = videoLookup.requirePublished(300001L);
        assertEquals(300001L, published.getVideoId());
        assertEquals(100001L, published.getUserId());
        assertEquals("已发布视频", published.getTitle());
        assertEquals(VideoStatus.PUBLISHED.getCode(), published.getStatus());

        for (Long id : List.of(300002L, 300003L, 300004L)) {
            BusinessException ex = assertThrows(BusinessException.class, () -> videoLookup.requirePublished(id));
            assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
        }
    }

    @Test
    void lockPublishedAndLockExistingExecuteForUpdateCorrectly() {
        Video lockedPublished = videoLookup.lockPublished(300001L);
        assertEquals(300001L, lockedPublished.getVideoId());
        assertEquals("已发布视频", lockedPublished.getTitle());

        for (Long id : List.of(300002L, 300003L, 300004L)) {
            BusinessException ex = assertThrows(BusinessException.class, () -> videoLookup.lockPublished(id));
            assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
        }

        assertEquals(300001L, videoLookup.lockExisting(300001L).getVideoId());
        assertEquals(300002L, videoLookup.lockExisting(300002L).getVideoId());
        BusinessException deleted = assertThrows(BusinessException.class, () -> videoLookup.lockExisting(300004L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), deleted.getCode());
    }

    @Test
    void findPublishedIdsFiltersOutUnpublishedDeletedAndMissing() {
        Set<Long> publishedIds = videoLookup.findPublishedIds(List.of(300001L, 300002L, 300003L, 300004L, 999999L));
        assertEquals(Set.of(300001L), publishedIds);
    }
}
