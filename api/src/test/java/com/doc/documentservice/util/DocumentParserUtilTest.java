package com.doc.documentservice.util;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentParserUtilTest {

    @Test
    void onlyMarkdownFilesAreAccepted() {
        assertTrue(DocumentParserUtil.isMarkdownFile("笔记.md"));
        assertTrue(DocumentParserUtil.isMarkdownFile("README.MARKDOWN"));
        assertFalse(DocumentParserUtil.isMarkdownFile("报告.docx"));
        assertFalse(DocumentParserUtil.isMarkdownFile("记录.txt"));
        assertFalse(DocumentParserUtil.isMarkdownFile("md"));
        assertFalse(DocumentParserUtil.isMarkdownFile(null));
    }

    @Test
    void utf8BomAndWindowsNewlinesAreDropped() {
        byte[] bytes = "﻿# 标题\r\n\r\n正文\r\n".getBytes(StandardCharsets.UTF_8);
        assertEquals("# 标题\n\n正文", DocumentParserUtil.decodeMarkdown(bytes));
    }

    @Test
    void gb18030FileIsNotGarbled() {
        byte[] bytes = "# 季度总结\n\n华东区增长 12%".getBytes(Charset.forName("GB18030"));
        assertEquals("# 季度总结\n\n华东区增长 12%", DocumentParserUtil.decodeMarkdown(bytes));
    }

    @Test
    void markdownToTextDropsTableSyntaxTaskMarkersFencesAndEscapes() {
        String text = DocumentParserUtil.markdownToText(String.join("\n\n",
                "#### 清单",
                "| 名称 | 数量 |\n| --- | --- |\n| 苹果 | 3 |",
                "- [x] 写周报\n- [ ] 买菜",
                "```js\nconst a = 1\n```",
                "价格 3\\*4，路径 a\\_b，R&amp;D 部门，<u>下划线</u>，管道 a\\|b"));

        assertTrue(text.contains("清单"));
        assertTrue(text.contains("名称 数量"));
        assertTrue(text.contains("苹果 3"));
        assertTrue(text.contains("写周报"));
        assertTrue(text.contains("const a = 1"));
        assertTrue(text.contains("价格 3*4，路径 a_b，R&D 部门，下划线，管道 a|b"));
        assertFalse(text.contains("---"));
        assertFalse(text.contains("[x]"));
        assertFalse(text.contains("```"));
        assertFalse(text.contains("####"));
    }
}
