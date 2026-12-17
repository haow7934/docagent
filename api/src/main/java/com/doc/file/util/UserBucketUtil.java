package com.doc.file.util;

// 按用户 ID 生成固定的 MinIO 存储桶名，用于用户自己的存储。
public final class UserBucketUtil {

    private UserBucketUtil() {
    }

    // 用户 ID 是数字，拼出来的名字总是合法的桶名。
    public static String bucketNameForUser(Long userId) {
        return "user-" + userId;
    }
}
