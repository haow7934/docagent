package com.doc.document.dto;

import lombok.Data;

import java.util.List;

// 文档更新DTO。正文不在里面：它在协同服务里，保存时由后端去读
@Data
public class DocumentUpdateDTO {

    private String title;

    private String category;

    private List<String> tags;

    private String changeLog;
}
