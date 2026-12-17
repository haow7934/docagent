package com.doc.agent.entity;

import com.fasterxml.jackson.annotation.JsonProperty;

// 记忆的四类。每类回答一个问题，丢掉的后果不同，超出预算时按这个决定先裁哪类。
public enum MemoryType {
    // @JsonProperty 是 remember 工具参数里的写法
    // 该怎么做
    @JsonProperty("preference") PREFERENCE("偏好"),
    // 不许做什么。裁记忆时永不裁这类：这个 agent 手里有销毁性工具
    @JsonProperty("constraint") CONSTRAINT("约束"),
    // 用户是谁：岗位、部门、文档写给谁看
    @JsonProperty("profile") PROFILE("用户身份"),
    // 用户提到的事指什么：项目、代号、常用的资料
    @JsonProperty("background") BACKGROUND("背景信息");

    private final String label;

    MemoryType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static MemoryType of(String value) {
        for (MemoryType type : values()) {
            if (type.name().equalsIgnoreCase(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("未知的记忆类型: " + value);
    }
}
