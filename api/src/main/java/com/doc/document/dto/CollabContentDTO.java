package com.doc.document.dto;

import lombok.Data;

// 协同服务回存的内容
@Data
public class CollabContentDTO {

    // 协同状态，JSON 里是 Base64
    private byte[] state;

    // 同一时刻的正文，由协同状态转换而来
    private String markdown;
}
