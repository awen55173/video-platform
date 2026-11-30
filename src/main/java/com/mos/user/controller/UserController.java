package com.mos.user.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.user.model.dto.LoginCodeRequest;
import com.mos.user.model.dto.LoginPasswordRequest;
import com.mos.user.model.dto.RegisterRequest;
import com.mos.user.model.dto.UpdateUserRequest;
import com.mos.user.model.vo.AuthVO;
import com.mos.user.model.vo.UserProfileVO;
import com.mos.user.service.UserService;
import com.mos.user.service.VerificationCodeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户注册、认证与个人资料接口
 */
@Validated
@RestController
@RequestMapping("/user")
public class UserController {

    private final VerificationCodeService verificationCodeService;
    private final UserService userService;

    public UserController(VerificationCodeService verificationCodeService, UserService userService) {
        this.verificationCodeService = verificationCodeService;
        this.userService = userService;
    }

    @GetMapping("/sendVerificationCode")
    public BaseResponse<Void> sendVerificationCode(
            @RequestParam @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email) {
        verificationCodeService.sendCode(email);
        return ResultUtils.success();
    }

    @PostMapping("/register")
    public BaseResponse<AuthVO> register(@Valid @RequestBody RegisterRequest request) {
        return ResultUtils.success(userService.register(request));
    }

    @PostMapping("/loginPassword")
    public BaseResponse<AuthVO> loginPassword(@Valid @RequestBody LoginPasswordRequest request) {
        return ResultUtils.success(userService.loginByPassword(request));
    }

    @PostMapping("/loginCode")
    public BaseResponse<AuthVO> loginCode(@Valid @RequestBody LoginCodeRequest request) {
        return ResultUtils.success(userService.loginByCode(request));
    }

    @GetMapping("/logout")
    public BaseResponse<Void> logout() {
        userService.logout();
        return ResultUtils.success();
    }

    @GetMapping("/info")
    public BaseResponse<UserProfileVO> info(@RequestParam Long userId) {
        return ResultUtils.success(userService.getPublicProfile(userId));
    }

    @PostMapping("/update")
    public BaseResponse<UserProfileVO> update(@Valid @RequestBody UpdateUserRequest request) {
        return ResultUtils.success(userService.updateProfile(request));
    }
}
