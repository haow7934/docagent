package com.doc.agent.core.message;

public record UserMessage(String content) implements ChatMessage {

    public UserMessage {
        content = content == null ? "" : content;
    }
}
