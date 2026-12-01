package com.mos.user.model.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

/**
 * 关注 / 取消关注请求参数
 */
@Data
public class FollowRequest {

    @NotNull(message = "目标用户ID不能为空")
    @Positive(message = "目标用户ID必须大于 0")
    private Long followeeId;

    private Long followerId;
}
