package com.hbsd.labselect.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 修改密码（三端共用）：必须提供原密码做二次校验，新密码不得与原密码相同。
 */
public record PasswordChangeReq(
        @NotBlank(message = "请输入原密码") String oldPassword,
        @NotBlank(message = "请输入新密码") String newPassword) {
}
