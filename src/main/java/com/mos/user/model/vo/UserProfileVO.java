package com.mos.user.model.vo;

import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户公开资料视图对象（不包含密码与敏感联系方式）
 */
@Data
@Builder
public class UserProfileVO {

    private Long userId;
    private String nickname;
    private String avatar;
    private Integer gender;
    private String description;
    private String role;
    private Long followers;
    private Long following;
    private Long videoCount;
    private LocalDateTime createTime;

    public static UserProfileVO from(User user, UserStats stats) {
        return UserProfileVO.builder()
                .userId(user.getUserId())
                .nickname(user.getNickname())
                .avatar(user.getAvatar())
                .gender(user.getGender())
                .description(user.getDescription())
                .role(user.getRole())
                .followers(stats != null && stats.getFollowers() != null ? stats.getFollowers() : 0L)
                .following(stats != null && stats.getFollowing() != null ? stats.getFollowing() : 0L)
                .videoCount(stats != null && stats.getVideoCount() != null ? stats.getVideoCount() : 0L)
                .createTime(user.getCreateTime())
                .build();
    }
}
