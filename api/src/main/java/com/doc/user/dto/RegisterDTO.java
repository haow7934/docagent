package com.doc.user.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

// 注册请求 DTO
@Data
public class RegisterDTO {
    // 用户名
    @NotEmpty(message = "用户名不能为空")
    private String username;

    // 密码
    @NotEmpty(message = "密码不能为空")
    private String password;
}
