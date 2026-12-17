package com.doc.agentservice.context;

public record SystemMessage(String content) implements ChatMessage {

    public SystemMessage {
        content = content == null ? "" : content;
    }
}
