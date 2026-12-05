package com.mos.creator.model.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 创作者上下架状态变更请求（基于期望当前状态的乐观校验）
 */
@Data
public class CreatorVideoStatusRequest {

    @NotNull(message = "缺少目标状态")
    private Integer targetStatus;

    @NotNull(message = "缺少期望状态")
    private Integer expectedStatus;
}
