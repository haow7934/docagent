package com.doc.agent.core.message;

public record SystemMessage(String content) implements ChatMessage {

    public SystemMessage {
        content = content == null ? "" : content;
    }
}
