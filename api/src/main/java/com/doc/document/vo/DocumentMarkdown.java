package com.doc.document.vo;

// 一篇文档现在的内容：标题和整篇 markdown。
public record DocumentMarkdown(String title, String markdown) {
}
