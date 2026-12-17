package com.doc.common.exception;

import com.doc.common.constant.ErrorCodeEnum;
import com.doc.common.model.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

/**
 *全局异常捕获（统一返回）
 * 使用@RestControllerAdvice注解实现全局异常处理，统一返回Result格式的错误信息
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理业务异常
     * @param e 业务异常
     * @return 统一返回结果
     */
    @ExceptionHandler(BusinessException.class)
    public Result<Void> handleBusinessException(BusinessException e) {
        log.error("业务异常: {}", e.getMessage());
        return Result.fail(e.getCode(), e.getMessage());
    }

    /**
     * 处理非法参数异常
     * @param e 非法参数异常
     * @return 统一返回结果
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public Result<Void> handleIllegalArgumentException(IllegalArgumentException e) {
        log.error("非法参数异常: {}", e.getMessage());
        return Result.fail(ErrorCodeEnum.BAD_REQUEST.getCode(), e.getMessage());
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public Result<Void> handleParameterValidation(HandlerMethodValidationException e) {
        return Result.fail(e.getAllErrors().get(0).getDefaultMessage());
    }

    @ExceptionHandler(SecurityException.class)
    public Result<Void> handleSecurityException(SecurityException e) {
        log.warn("越权访问: {}", e.getMessage());
        return Result.fail(ErrorCodeEnum.FORBIDDEN.getCode(), e.getMessage());
    }

    /**
     * 处理所有未捕获的异常（兜底处理）
     * @param e 异常
     * @return 统一返回结果
     */
    @ExceptionHandler(Exception.class)
    public Result<Void> handleException(Exception e) {
        log.error("系统异常: ", e);
        return Result.fail(ErrorCodeEnum.INTERNAL_SERVER_ERROR);
    }
}
