package com.doc.document.mq;

// 导入一篇上传的文档。正文已经存好，消息里只带 id。
public record DocumentImportMessage(String documentId) {
}
