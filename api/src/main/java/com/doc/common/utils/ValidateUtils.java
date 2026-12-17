package com.doc.common.utils;

import com.doc.common.constant.CommonConstant;
import com.doc.common.exception.BusinessException;

import java.util.regex.Pattern;

/**
 *参数校验工具（非空/格式）
 */
public class ValidateUtils {

    private static final Pattern EMAIL_PATTERN = Pattern.compile(CommonConstant.EMAIL_REGEX);
    private static final Pattern PHONE_PATTERN = Pattern.compile(CommonConstant.PHONE_REGEX);

    /**
     * 校验字符串非空
     * @param str 待校验字符串
     * @param message 错误消息
     */
    public static void notEmpty(String str, String message) {
        if (str == null || str.isEmpty()) {
            throw new BusinessException(message);
        }
    }

    /**
     * 校验邮箱格式
     * @param email 待校验邮箱
     * @param message 错误消息
     */
    public static void email(String email, String message) {
        notEmpty(email, message);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new BusinessException(message);
        }
    }

    /**
     * 校验手机号格式
     * @param phone 待校验手机号
     * @param message 错误消息
     */
    public static void phone(String phone, String message) {
        notEmpty(phone, message);
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            throw new BusinessException(message);
        }
    }
}
