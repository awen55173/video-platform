package com.mos.user.model.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改个人资料请求参数
 */
@Data
public class UpdateUserRequest {

    private Long userId;

    @Size(min = 1, max = 64, message = "昵称长度需在1到64位之间")
    private String nickname;

    @Size(max = 2048, message = "头像地址长度不能超过2048")
    private String avatar;

    @Min(value = 0, message = "性别参数不合法")
    @Max(value = 2, message = "性别参数不合法")
    private Integer gender;

    @Size(max = 1024, message = "简介长度不能超过1024位")
    private String description;
}
