package com.mos.comment.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.comment.model.entity.Comment;
import org.apache.ibatis.annotations.Mapper;

/**
 * 视频评论表 Mapper
 */
@Mapper
public interface CommentMapper extends BaseMapper<Comment> {
}
