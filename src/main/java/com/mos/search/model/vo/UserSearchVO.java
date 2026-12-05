package com.mos.search.model.vo;

import com.mos.search.model.doc.UserDoc;

/**
 * 用户搜索结果视图对象
 */
public record UserSearchVO(
        Long userId,
        String nickname,
        String avatar,
        String description,
        Long followers,
        Long videoCount
) {

    public static UserSearchVO from(UserDoc doc) {
        return new UserSearchVO(
                doc.getId(),
                doc.getNickname(),
                doc.getAvatar(),
                doc.getDescription(),
                doc.getFollowers() != null ? doc.getFollowers() : 0L,
                doc.getVideoCount() != null ? doc.getVideoCount() : 0L
        );
    }
}
