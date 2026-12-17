package com.doc.documentservice.controller;

import com.doc.common.model.Result;
import com.doc.common.utils.RabbitMQUtil;
import com.doc.config.RabbitMQConfig;
import com.doc.documentservice.service.FileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 编辑器里插入的图片：上传和预览。路径保持 /api/files，已有文档里存的图片地址都指向这里。
 */
@Slf4j
@RestController
@RequestMapping("/api/files")
@Tag(name = "文件管理", description = "编辑器图片的上传、预览")
public class FileController {

    @Autowired
    private FileService fileService;

    @Autowired
    private RabbitMQUtil rabbitMQUtil;

    /**
     * 单文件上传
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "单文件上传", description = "上传单个文件到服务器")
    public Result<Map<String, String>> upload(@RequestParam("file") MultipartFile file,
                                              @RequestHeader(value = "X-User-Id", required = false) String userId) {
        log.info("=== 收到文件上传请求 ===");
        log.info("文件名: {}, 文件大小: {}, 文件类型: {}",
            file.getOriginalFilename(), file.getSize(), file.getContentType());
        try {
            String fileId = fileService.upload(file);
            log.info("文件上传成功，文件ID: {}", fileId);

            Map<String, Object> message = new HashMap<>();
            message.put("fileId", fileId);
            message.put("fileName", file.getOriginalFilename());
            message.put("fileSize", file.getSize());
            message.put("userId", userId);
            message.put("timestamp", LocalDateTime.now().toString());

            try {
                log.info("发送文件上传消息到 RabbitMQ");
                rabbitMQUtil.send(RabbitMQConfig.FILE_EXCHANGE, RabbitMQConfig.FILE_UPLOAD_ROUTING_KEY, message);
            } catch (Exception mqException) {
                log.warn("文件已保存，但上传事件发送 RabbitMQ 失败: fileId={}, error={}",
                        fileId, mqException.getMessage(), mqException);
            }

            return Result.success(Map.of("fileId", fileId, "message", "文件上传成功"));
        } catch (Exception e) {
            log.error("文件上传失败: {}", e.getMessage(), e);
            return Result.fail("文件上传失败: " + e.getMessage());
        }
    }

    /**
     * 文件预览
     */
    @GetMapping("/preview/{fileId}")
    @Operation(summary = "文件预览", description = "预览指定文件")
    public ResponseEntity<byte[]> preview(@Parameter(description = "文件ID") @PathVariable String fileId) {
        try {
            byte[] fileBytes = fileService.download(fileId);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
            return ResponseEntity.ok()
                    .headers(headers)
                    .body(fileBytes);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(("文件预览失败: " + e.getMessage()).getBytes());
        }
    }

}
