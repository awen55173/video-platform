package com.mos.upload.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.upload.model.entity.FileRecord;
import org.apache.ibatis.annotations.Mapper;

/**
 * 已完成上传文件表 Mapper
 */
@Mapper
public interface FileRecordMapper extends BaseMapper<FileRecord> {
}
