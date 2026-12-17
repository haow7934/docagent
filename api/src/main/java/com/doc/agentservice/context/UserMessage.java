package com.doc.agentservice.context;

public record UserMessage(String content) implements ChatMessage {

    public UserMessage {
        content = content == null ? "" : content;
    }
}
