package com.doc.file.controller;

import com.doc.common.exception.BusinessException;
import com.doc.common.model.Result;
import com.doc.file.service.FileService;
import com.doc.file.util.ImageTypeUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Map;

// 编辑器里插入的图片：上传和预览。路径保持 /api/files，已有文档里存的图片地址都指向这里。
@Slf4j
@RestController
@RequestMapping("/api/files")
@Tag(name = "文件管理", description = "编辑器图片的上传、预览")
public class FileController {

    @Autowired
    private FileService fileService;

    // 单文件上传
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "单文件上传", description = "上传单个文件到服务器")
    public Result<Map<String, String>> upload(@RequestParam("file") MultipartFile file) {
        String fileId = fileService.upload(file);
        log.info("图片上传成功: fileId={}, 文件名={}, 大小={}", fileId, file.getOriginalFilename(), file.getSize());
        return Result.success(Map.of("fileId", fileId, "message", "文件上传成功"));
    }

    // 文件预览
    @GetMapping("/preview/{fileId}")
    @Operation(summary = "文件预览", description = "预览指定文件")
    public ResponseEntity<byte[]> preview(@Parameter(description = "文件ID") @PathVariable String fileId) {
        try {
            byte[] fileBytes = fileService.download(fileId);
            MediaType imageType = ImageTypeUtil.detect(fileBytes);
            if (imageType == null) {
                throw new BusinessException("该文件不是图片");
            }
            // 标明是图片，单独打开地址时浏览器直接显示，不会下载
            return ResponseEntity.ok()
                    .contentType(imageType)
                    .body(fileBytes);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                    .body(("文件预览失败: " + e.getMessage()).getBytes(StandardCharsets.UTF_8));
        }
    }

}
