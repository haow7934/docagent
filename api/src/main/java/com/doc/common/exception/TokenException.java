package com.doc.common.exception;

import com.doc.common.constant.ErrorCodeEnum;

/**
 * 令牌的签名、过期时间或类型不对。两个调用方都自己接住它：JWT 过滤器清掉认证上下文，
 * 刷新令牌转成 {@link BusinessException}，所以它不会走到全局异常处理。
 */
public class TokenException extends RuntimeException {

    public TokenException(ErrorCodeEnum errorCodeEnum) {
        super(errorCodeEnum.getMessage());
    }
}
