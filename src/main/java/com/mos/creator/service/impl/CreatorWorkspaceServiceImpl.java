package com.mos.creator.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.creator.service.CreatorWorkspaceService;
import com.mos.security.CurrentUser;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 创作者工作台服务实现
 */
@Service
public class CreatorWorkspaceServiceImpl implements CreatorWorkspaceService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 20;
    public static final int MAX_PAGE = 500;

    private final VideoMapper videoMapper;
    private final VideoStatsMapper videoStatsMapper;

    public CreatorWorkspaceServiceImpl(VideoMapper videoMapper, VideoStatsMapper videoStatsMapper) {
        this.videoMapper = videoMapper;
        this.videoStatsMapper = videoStatsMapper;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Video owned(long actorUserId, long videoId) {
        ThrowUtils.throwIf(actorUserId <= 0 || videoId <= 0, ErrorCode.PARAMS_ERROR, "参数非法");
        Video video = videoMapper.selectOwnedForUpdate(videoId, actorUserId);
        // 刻意不区分“不存在”和“不是你的”，防止探测他人稿件 ID
        if (video == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在");
        }
        return video;
    }

    @Override
    public CreatorPageVO<CreatorVideoItemVO> listVideos(int page, int pageSize) {
        long actorUserId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(page < 1 || page > MAX_PAGE, ErrorCode.PARAMS_ERROR,
                "页码必须在 1 到 " + MAX_PAGE + " 之间");
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE, ErrorCode.PARAMS_ERROR,
                "每页数量必须在 1 到 " + MAX_PAGE_SIZE + " 之间");

        int offset = (page - 1) * pageSize;
        List<Video> rows = videoMapper.selectCreatorVideosPage(actorUserId, offset, pageSize + 1);
        boolean hasMore = rows.size() > pageSize;
        List<Video> pageRows = hasMore ? rows.subList(0, pageSize) : rows;
        if (pageRows.isEmpty()) {
            return CreatorPageVO.<CreatorVideoItemVO>builder()
                    .page(page)
                    .pageSize(pageSize)
                    .hasMore(false)
                    .items(List.of())
                    .build();
        }

        List<Long> videoIds = pageRows.stream().map(Video::getVideoId).toList();
        Map<Long, VideoStats> statsMap = videoStatsMapper.selectBatchIds(videoIds).stream()
                .collect(Collectors.toMap(VideoStats::getVideoId, Function.identity(), (a, b) -> a));

        List<CreatorVideoItemVO> items = pageRows.stream()
                .map(video -> CreatorVideoItemVO.from(video, statsMap.get(video.getVideoId())))
                .toList();

        return CreatorPageVO.<CreatorVideoItemVO>builder()
                .page(page)
                .pageSize(pageSize)
                .hasMore(hasMore)
                .items(items)
                .build();
    }
}
