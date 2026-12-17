package com.doc.agentservice.context;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.session.SessionMessage;
import com.doc.agentservice.session.SessionSummary;
import com.doc.agentservice.session.SessionSummaryMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 小压缩：较早的长工具结果在会话记录里改写成摘录或占位，原文存进存档列，模型要用时用
 * tool_result_read 读回来。
 *
 * <p>按轮分三档：最近几轮不动；再往前几轮留开头和结尾；更早的只留占位。一条带工具调用的
 * 模型回复和它的结果算一轮，只数摘要覆盖位置之后的。外壳（工具名、状态、说明）不动，
 * 只换 {@code data}；每次都从原文重新生成，所以下一次小压缩能把留首尾的降成只留占位。</p>
 *
 * <p>改在表里，两次小压缩之间每一轮读到的都一样，前缀缓存不受影响。</p>
 */
@Component
public class MicroCompactor {

    private static final int EXCERPT_CHARS = 100;

    @Autowired
    private SessionManager sessionManager;

    @Autowired
    private SessionSummaryMapper summaryMapper;

    @Autowired
    private ObjectMapper objectMapper;

    /** {@code data} 不超过这么多字的结果不动 */
    @Value("${ai.agent.offload-min-chars}")
    private int minChars;

    /** 最近这么多轮不动 */
    @Value("${ai.agent.offload-keep-rounds}")
    private int keepRounds;

    /** 到这一轮为止留开头和结尾，更早的只留占位 */
    @Value("${ai.agent.offload-excerpt-rounds}")
    private int excerptRounds;

    public void compact(AgentState state) {
        SessionSummary summary = summaryMapper.selectById(state.getSessionId());
        List<SessionMessage> history = sessionManager.getHistoryFrom(
                state.getSessionId(), summary == null ? null : summary.getCoveredTo() + 1);

        // 从最新的往前数：工具结果排在它那一轮的模型回复后面，先遇到结果、再遇到回复
        int roundsAfter = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            SessionMessage message = history.get(i);
            if ("assistant".equals(message.getRole())
                    && message.getToolCalls() != null && !message.getToolCalls().isEmpty()) {
                roundsAfter++;
            } else if ("tool".equals(message.getRole()) && roundsAfter >= keepRounds) {
                compact(message, roundsAfter < excerptRounds);
            }
        }
    }

    private void compact(SessionMessage message, boolean keepExcerpt) {
        String original = message.getArchivedContent() != null
                ? message.getArchivedContent() : message.getContent();
        ObjectNode root;
        try {
            root = (ObjectNode) objectMapper.readTree(original);
        } catch (JsonProcessingException e) {
            // 工具结果都是 JSON；读不出来就没法只换 data，原样留着
            return;
        }
        String data = root.path("data").toString();
        if (data.length() <= minChars) {
            return;
        }

        ObjectNode compacted = root.putObject("data");
        if (keepExcerpt) {
            // 按码点截，不把一个字的两半拆开
            compacted.put("excerpt", data.substring(0, data.offsetByCodePoints(0, EXCERPT_CHARS)) + "……"
                    + data.substring(data.offsetByCodePoints(data.length(), -EXCERPT_CHARS)));
        }
        compacted.put("archived", message.getToolCallId());
        compacted.put("total", data.length());
        String content = root.toString();
        if (!content.equals(message.getContent())) {
            sessionManager.compactToolResult(message.getId(), content, original);
        }
    }
}
