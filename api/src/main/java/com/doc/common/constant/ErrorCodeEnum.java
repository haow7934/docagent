package com.doc.common.constant;

/**
 *错误码枚举（200/401/500等）
 */
public enum ErrorCodeEnum {
    // 成功
    SUCCESS(200, "操作成功"),

    // 客户端错误
    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未授权，请重新登录"),
    FORBIDDEN(403, "拒绝访问"),

    // 服务端错误
    INTERNAL_SERVER_ERROR(500, "服务器内部错误"),

    // 业务错误
    BUSINESS_ERROR(600, "业务逻辑错误"),
    PERMISSION_ERROR(603, "权限错误"),
    TOKEN_ERROR(604, "令牌错误"),
    USER_NOT_FOUND(606, "用户不存在"),
    USER_EXISTED(607, "用户已存在"),
    PASSWORD_ERROR(608, "密码错误");

    private final Integer code;
    private final String message;

    ErrorCodeEnum(Integer code, String message) {
        this.code = code;
        this.message = message;
    }

    public Integer getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
