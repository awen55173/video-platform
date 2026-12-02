package com.mos.upload.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.upload.model.entity.UploadSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 分片上传会话表 Mapper
 */
@Mapper
public interface UploadSessionMapper extends BaseMapper<UploadSession> {

    /**
     * 查找同用户、同哈希、同大小、同类型且未过期的可复用上传会话（优先级：COMPLETE > MERGING > UPLOADING）
     */
    @Select("""
            SELECT upload_id, owner_id, file_hash, size_bytes, file_type, status, fence,
                   lease_until, file_url, create_time, update_time, expires_at, cleaned_at
            FROM upload_session
            WHERE owner_id = #{ownerId}
              AND file_hash = #{fileHash}
              AND size_bytes = #{sizeBytes}
              AND file_type = #{fileType}
              AND expires_at > #{now}
            ORDER BY CASE status
                       WHEN 'COMPLETE' THEN 0
                       WHEN 'MERGING' THEN 1
                       ELSE 2
                     END,
                     create_time DESC
            LIMIT 1
            """)
    UploadSession selectReusableSession(
            @Param("ownerId") Long ownerId,
            @Param("fileHash") String fileHash,
            @Param("sizeBytes") Long sizeBytes,
            @Param("fileType") String fileType,
            @Param("now") LocalDateTime now);

    /**
     * 统计用户当前未过期的进行中会话数（UPLOADING / MERGING）
     */
    @Select("""
            SELECT COUNT(*)
            FROM upload_session
            WHERE owner_id = #{ownerId}
              AND status IN ('UPLOADING', 'MERGING')
              AND expires_at > #{now}
            """)
    int countActiveSessions(@Param("ownerId") Long ownerId, @Param("now") LocalDateTime now);

    /**
     * 对上传会话行加排他锁，需在事务内调用
     */
    @Select("""
            SELECT upload_id, owner_id, file_hash, size_bytes, file_type, status, fence,
                   lease_until, file_url, create_time, update_time, expires_at, cleaned_at
            FROM upload_session
            WHERE upload_id = #{uploadId}
            FOR UPDATE
            """)
    UploadSession selectByIdForUpdate(@Param("uploadId") String uploadId);

    /**
     * 进入合并中状态并推进栅栏号与租约截止时间
     */
    @Update("""
            UPDATE upload_session
            SET status = 'MERGING',
                fence = #{newFence},
                lease_until = #{leaseUntil},
                update_time = #{now}
            WHERE upload_id = #{uploadId}
            """)
    int updateToMerging(
            @Param("uploadId") String uploadId,
            @Param("newFence") long newFence,
            @Param("leaseUntil") LocalDateTime leaseUntil,
            @Param("now") LocalDateTime now);

    /**
     * 仅在状态与栅栏号匹配时回滚为 UPLOADING 并清空租约
     */
    @Update("""
            UPDATE upload_session
            SET status = 'UPLOADING',
                lease_until = NULL,
                update_time = #{now}
            WHERE upload_id = #{uploadId}
              AND status = 'MERGING'
              AND fence = #{expectedFence}
            """)
    int revertToUploading(
            @Param("uploadId") String uploadId,
            @Param("expectedFence") long expectedFence,
            @Param("now") LocalDateTime now);

    /**
     * 仅在状态与栅栏号匹配时确认完成合并并写入最终文件地址
     */
    @Update("""
            UPDATE upload_session
            SET status = 'COMPLETE',
                lease_until = NULL,
                file_url = #{fileUrl},
                update_time = #{now}
            WHERE upload_id = #{uploadId}
              AND status = 'MERGING'
              AND fence = #{expectedFence}
            """)
    int completeMerge(
            @Param("uploadId") String uploadId,
            @Param("expectedFence") long expectedFence,
            @Param("fileUrl") String fileUrl,
            @Param("now") LocalDateTime now);
}
