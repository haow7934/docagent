package com.doc.common.exception;

import com.doc.common.constant.ErrorCodeEnum;
import lombok.Getter;

/**
 *自定义业务异常（可控）
 * 用于处理业务逻辑中的可控异常，如数据不存在、业务规则不满足等
 */
@Getter
public class BusinessException extends RuntimeException {
    private final Integer code;

    /**
     * 构造函数：仅指定错误消息
     * @param message 错误消息
     */
    public BusinessException(String message) {
        super(message);
        this.code = ErrorCodeEnum.BUSINESS_ERROR.getCode();
    }

    /**
     * 构造函数：使用错误码枚举
     * @param errorCodeEnum 错误码枚举
     */
    public BusinessException(ErrorCodeEnum errorCodeEnum) {
        super(errorCodeEnum.getMessage());
        this.code = errorCodeEnum.getCode();
    }
}
