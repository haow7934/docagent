package com.doc.agentservice.context;

/**
 * 消息链上的一条消息，对应 OpenAI 协议里的四种角色。
 *
 * <p>只描述发给模型和模型回来的内容，与哪家 SDK 无关：协议的细节只在
 * {@link com.doc.agentservice.llm.LlmClient} 里出现。</p>
 */
public sealed interface ChatMessage
        permits SystemMessage, UserMessage, AssistantMessage, ToolMessage {

    /** 正文；工具消息是工具结果。没有内容时是空串，不是 null。 */
    String content();
}
