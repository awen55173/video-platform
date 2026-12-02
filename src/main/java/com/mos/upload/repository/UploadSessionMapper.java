package com.mos.upload.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.upload.model.entity.UploadSession;
import org.apache.ibatis.annotations.Mapper;

/**
 * 分片上传会话表 Mapper
 */
@Mapper
public interface UploadSessionMapper extends BaseMapper<UploadSession> {
}
