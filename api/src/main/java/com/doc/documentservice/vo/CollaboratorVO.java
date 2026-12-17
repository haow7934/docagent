package com.doc.documentservice.vo;

import lombok.Data;

/** 协作者名单里的一行。role：owner / editor / viewer。 */
@Data
public class CollaboratorVO {
    private Long userId;
    private String username;
    private String role;
}
