package com.doc.agentservice.context;

import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.session.SessionMessage;
import com.doc.agentservice.session.SessionSummary;
import com.doc.agentservice.session.SessionSummaryMapper;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.llm.LlmClient;
import com.doc.agentservice.prompt.PromptEngineeringService;
import com.doc.agentservice.tool.AgentToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 大压缩：把当前任务之前的轮次折成一份摘要。
 *
 * <p>链放不下时才做，只折丢了原话也无妨的部分。当前任务整段保留：它是进行中的推理，折掉一半就接不上了。</p>
 *
 * <p>用户的原话照抄，不让模型概括：那是用户到底要什么的唯一记录，交给模型压缩，约束往往比它自己的推理先被改写掉。
 * 涉及的文档也从工具调用里读出来，不从文字推断，摘要写成什么样都不会丢。</p>
 *
 * <p>其余部分由模型写：发给它小压缩之前的链，截到当前任务开头，后面接压缩指令，工具照带。这是上一次调用
 * 所发内容的前缀，模型服务有缓存，大压缩除了摘要本身几乎不花钱；模型读到的也是原本的轮次和工具调用，
 * 不是一份文字记录。</p>
 */
@Component
public class AutoCompactor {

    private static final Logger log = LoggerFactory.getLogger(AutoCompactor.class);
    private static final Pattern DOCUMENT_ID =
            Pattern.compile("\"documentId\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private SessionManager sessionManager;

    @Autowired
    private PromptEngineeringService promptEngineeringService;

    @Autowired
    private SessionSummaryMapper summaryMapper;

    @Autowired
    private LlmClient modelClient;

    @Autowired
    private AgentToolRegistry toolRegistry;

    /**
     * @param chain 这一轮小压缩之前拼好的链，它的前缀上一轮刚发给模型
     * @return false 表示已经折不动了，这次运行只能停
     */
    public boolean compact(AgentState state, List<ChatMessage> chain) {
        SessionSummary existing = summaryMapper.selectById(state.getSessionId());
        List<SessionMessage> foldable = new ArrayList<>();
        for (SessionMessage message : sessionManager.getHistoryFrom(
                state.getSessionId(),
                existing == null ? null : existing.getCoveredTo() + 1)) {
            if (state.getTaskId().equals(message.getTaskId())) {
                break;
            }
            foldable.add(message);
        }
        if (foldable.isEmpty()) {
            return false;
        }

        Long coveredTo = foldable.get(foldable.size() - 1).getId();
        SessionSummary summary = new SessionSummary();
        summary.setSessionId(state.getSessionId());
        summary.setSummaryText(summarise(state, existing, foldable, chain));
        summary.setCoveredTo(coveredTo);
        summaryMapper.upsert(summary);
        log.info("Compacted session {} up to {}: {} entries folded",
                state.getSessionId(), coveredTo, foldable.size());
        return true;
    }

    private String summarise(AgentState state,
                             SessionSummary existing,
                             List<SessionMessage> foldable,
                             List<ChatMessage> chain) {
        String kept = verbatim(existing, foldable);
        try {
            // 当前任务从用户这次的原话开始，不折，也就不发
            List<ChatMessage> messages = new ArrayList<>(
                    chain.subList(0, chain.lastIndexOf(new UserMessage(state.getConfig().goal()))));
            messages.add(new UserMessage(promptEngineeringService.compactionInstruction()));
            // 工具定义照带：模型服务把它排在系统提示词后面，不带的话前缀从那里就断了
            String written = modelClient.complete(state.getConfig().model(), messages,
                    toolRegistry.modelTools(state.getConfig().availableTools())).message().content();
            return written.isBlank() ? kept : kept + "\n\n【经过】\n" + written.trim();
        } catch (Exception e) {
            // 最要紧的部分不靠模型，模型不可用时只少些细节，大压缩照样完成
            log.warn("Falling back to extraction for session {}: {}",
                    state.getSessionId(), e.getMessage());
            return kept;
        }
    }

    /** 摘要里照抄、不经模型的部分：用户提过的要求和涉及的文档。 */
    private String verbatim(SessionSummary existing, List<SessionMessage> foldable) {
        StringBuilder text = new StringBuilder("以下是更早对话的摘要。\n");
        if (existing != null) {
            text.append('\n').append(existing.getSummaryText().trim()).append('\n');
        }

        List<String> questions = new ArrayList<>();
        Set<String> documentIds = new LinkedHashSet<>();
        for (SessionMessage message : foldable) {
            if ("user".equals(message.getRole()) && message.getContent() != null
                    && !message.getContent().isBlank()) {
                questions.add(message.getContent().trim());
            }
            List<AssistantMessage.ToolCall> calls = message.getToolCalls();
            if (calls == null) {
                continue;
            }
            for (AssistantMessage.ToolCall call : calls) {
                Matcher matcher = DOCUMENT_ID.matcher(call.arguments());
                while (matcher.find()) {
                    documentIds.add(matcher.group(1));
                }
            }
        }

        if (!questions.isEmpty()) {
            text.append("\n【用户提出过】\n");
            questions.forEach(question -> text.append("- ").append(question).append('\n'));
        }
        if (!documentIds.isEmpty()) {
            text.append("\n【涉及的文档】\n");
            documentIds.forEach(id -> text.append("- ").append(id).append('\n'));
        }
        return text.toString();
    }
}
