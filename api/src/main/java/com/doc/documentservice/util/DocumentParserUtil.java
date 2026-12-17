package com.doc.documentservice.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 上传的 Markdown 文件转成正文，以及 Markdown 正文转纯文本、摘要。
 */
public class DocumentParserUtil {

    private static final Logger log = LoggerFactory.getLogger(DocumentParserUtil.class);

    /** 扩展名是 .md 或 .markdown，不分大小写 */
    public static boolean isMarkdownFile(String fileName) {
        String name = fileName == null ? "" : fileName.toLowerCase();
        return name.endsWith(".md") || name.endsWith(".markdown");
    }

    /**
     * Markdown 文件的字节转正文：UTF-8 解不出来就按 GB18030 再来一次，换行统一成 {@code \n}。
     *
     * <p>国内不少文件是 GBK/GB18030 存的。硬编码 UTF-8 的话它们整篇是乱码，
     * 而乱码不会报错，会一路存进文档和摘要。</p>
     */
    public static String decodeMarkdown(byte[] content) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
            // 记事本等工具保存的 UTF-8 带 BOM，不去掉会变成正文开头的一个不可见字符
            if (text.startsWith("﻿")) {
                text = text.substring(1);
            }
        } catch (CharacterCodingException notUtf8) {
            log.info("按 UTF-8 解码失败，回退 GB18030");
            text = new String(content, Charset.forName("GB18030"));
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    /**
     * markdown 正文转纯文本，标记不算字数。
     *
     * <p>正文是编辑器 ydoc 派生出的 markdown，统计和摘要要的是人读到的字符，
     * {@code ## } 和 {@code **} 是格式不是内容。</p>
     */
    public static String markdownToText(String markdown) {
        if (markdown == null) {
            return "";
        }
        return markdown
                // 代码块的围栏行
                .replaceAll("(?m)^\\s*```.*$", "")
                // 表格：分隔行整行去掉，单元格之间的竖线换成空格（转义的 \| 是正文，留着）
                .replaceAll("(?m)^\\s*\\|?(\\s*:?-{3,}:?\\s*\\|)+\\s*:?-{0,}:?\\s*$", "")
                .replaceAll("(?m)^\\s*\\|\\s?", "")
                .replaceAll("(?m)\\s?(?<!\\\\)\\|\\s*$", "")
                .replaceAll("\\s*(?<!\\\\)\\|\\s*", " ")
                .replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "")
                .replaceAll("(?m)^\\s{0,3}>\\s?", "")
                .replaceAll("(?m)^\\s*([-*+]|\\d+\\.)\\s+(\\[[ xX]\\]\\s+)?", "")
                .replaceAll("(?m)^\\s{0,3}(-{3,}|\\*{3,})\\s*$", "")
                .replaceAll("!\\[[^\\]]*\\](\\([^)]*\\))?", "")
                .replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("\\*\\*([^*]+)\\*\\*", "$1")
                .replaceAll("~~([^~]+)~~", "$1")
                .replaceAll("\\*([^*]+)\\*", "$1")
                .replaceAll("`([^`]+)`", "$1")
                .replaceAll("</?u>", "")
                // 规范写法里转义过的符号和 HTML 实体还原成字符
                .replaceAll("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|<>~])", "$1")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&amp;", "&")
                .trim();
    }

    /**
     * 获取文档摘要。
     *
     * <p>先剥标记再截断：正文是编辑器派生的 markdown，直接截前 200 字会截出
     * {@code ## 标题} 这种东西，而且很可能截在标记中间。空白（含换行）并成一个空格。</p>
     */
    public static String getSummary(String text, int maxLength) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        text = markdownToText(text).replaceAll("\\s+", " ").trim();
        if (text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength) + "...";
    }
}
