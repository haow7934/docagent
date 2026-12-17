package com.doc.common.constant;

/**
 * 通用常量：注册时校验邮箱和手机号的正则、JWT 的声明名
 */
public class CommonConstant {
    public static final String EMAIL_REGEX = "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$";
    public static final String PHONE_REGEX = "^1[3-9]\\d{9}$";

    public static final String TOKEN_CLAIM_USER_ID = "userId";
    public static final String TOKEN_CLAIM_USERNAME = "username";
    public static final String TOKEN_CLAIM_ROLE = "role";
    // 令牌类型：访问令牌调接口，刷新令牌只能换新的访问令牌，两者不能混用
    public static final String TOKEN_CLAIM_TYPE = "type";
    public static final String TOKEN_TYPE_ACCESS = "access";
    public static final String TOKEN_TYPE_REFRESH = "refresh";
}
