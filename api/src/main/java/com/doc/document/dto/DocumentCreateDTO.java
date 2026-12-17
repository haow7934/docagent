package com.doc.document.dto;

import lombok.Data;

import java.util.List;

/**
 * 文档创建DTO。
 *
 * <p>用在两处：Agent 写好正文建文档，用户在文档库里新建空白文档。上传文件建文档走
 * {@code POST /api/documents/upload}，原件不经过这里。</p>
 */
@Data
public class DocumentCreateDTO {

    private String title;

    // 正文，markdown。不传就是空白文档。
    private String content;

    private String category;

    private List<String> tags;
}
