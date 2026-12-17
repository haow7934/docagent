package com.doc.documentservice.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 文档VO
 */
@Data
public class DocumentVO {

    private String id;

    private String title;

    private String content;

    private String summary;

    private List<String> keywords;

    private Long userId;

    private String bucketName;

    private String objectName;

    private String category;

    private List<String> tags;

    private Integer version;

    private String status;

    /** 当前用户能不能改这篇文档，只在查单篇时给出。协同服务按它把只读用户的连接设成只读 */
    private Boolean canEdit;

    private String createdBy;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
