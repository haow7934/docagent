package com.doc.document.controller;

import com.doc.document.dto.CollabContentDTO;
import com.doc.document.service.DocumentService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 协同服务存取文档内容的内部接口，凭密钥调用（见 SecurityConfig），不对外。
 *
 * <p>不包 {@code Result}，用真实的状态码：协同服务只看状态码。把错误当成「没有内容」，
 * 它会按空文档打开，下一次回存就把真实内容盖掉。</p>
 */
@Slf4j
@Hidden
@RestController
@RequestMapping("/internal/collab/documents")
public class CollabStorageController {

    @Autowired
    private DocumentService documentService;

    // 读协同状态。404 只表示还没存过，协同服务从空文档开始。
    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<byte[]> load(@PathVariable String id) {
        byte[] state = documentService.getYdocState(id);
        return state == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(state);
    }

    // 存下协同状态和正文。404 表示文档已经删除，剩下的改动不用存。
    @PutMapping("/{id}")
    public ResponseEntity<Void> save(@PathVariable String id, @RequestBody CollabContentDTO content) {
        boolean saved = documentService.saveCollabContent(id, content.getState(), content.getMarkdown());
        return saved ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
    }

    // 还在导入、存储出错等。全局的处理会返回 HTTP 200，所以这里单独处理。
    @ExceptionHandler(Exception.class)
    public ResponseEntity<String> failed(Exception e) {
        log.warn("协同服务存取文档内容失败", e);
        // 要写明 UTF-8，纯文本默认的编码写不出中文
        return ResponseEntity.internalServerError()
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body(e.getMessage());
    }
}
