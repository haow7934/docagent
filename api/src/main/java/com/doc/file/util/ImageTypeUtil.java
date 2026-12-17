package com.doc.file.util;

import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;

// 按文件开头的格式标识判断图片类型。扩展名和 Content-Type 由上传的人填写，不能作为依据。
public final class ImageTypeUtil {

    // 判断类型要用到的文件开头长度
    public static final int HEADER_LENGTH = 12;

    private ImageTypeUtil() {
    }

    /**
     * @param content 文件内容，只有开头 {@link #HEADER_LENGTH} 个字节也可以
     * @return 不是支持的图片时为 null
     */
    public static MediaType detect(byte[] content) {
        // ISO_8859_1 把每个字节原样对应成一个字符
        int length = Math.min(content.length, HEADER_LENGTH);
        String header = new String(content, 0, length, StandardCharsets.ISO_8859_1);
        if (header.startsWith("\u0089PNG")) {
            return MediaType.IMAGE_PNG;
        }
        if (header.startsWith("\u00FF\u00D8\u00FF")) {
            return MediaType.IMAGE_JPEG;
        }
        if (header.startsWith("GIF8")) {
            return MediaType.IMAGE_GIF;
        }
        if (header.startsWith("RIFF") && header.startsWith("WEBP", 8)) {
            return MediaType.valueOf("image/webp");
        }
        return null;
    }
}
