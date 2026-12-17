package com.doc.documentservice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档实体类
 */
@Data
@TableName("document")
public class Document {

    /** 记录已建、内容还没建好。上传的文件在 MQ 的消费者里解析，这段时间文档不能打开 */
    public static final String STATUS_PROCESSING = "processing";
    public static final String STATUS_ACTIVE = "active";
    /** 上传的文件解析失败，原因写在 summary 里 */
    public static final String STATUS_FAILED = "failed";

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    private String title;

    private String content;

    private String summary;

    private String keywords;

    private Long userId;

    private String bucketName;

    private String objectName;

    private String status;

    private Integer version;

    private String category;

    private String tags;

    private String createdBy;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
