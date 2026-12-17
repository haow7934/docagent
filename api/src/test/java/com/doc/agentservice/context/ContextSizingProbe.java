package com.doc.agentservice.context;

import com.doc.agentservice.llm.LlmClient;
import com.doc.agentservice.prompt.PromptEngineeringService;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.session.SessionMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.model.NewTaskRequest;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentTaskResponse;
import com.doc.agentservice.task.AgentTaskService;
import com.doc.agentservice.task.CheckpointStore;
import com.doc.agentservice.tool.AgentToolRegistry;
import com.doc.documentservice.dto.DocumentCreateDTO;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.vo.DocumentVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 实测一次请求的真实开销，压缩参数按实数定，不按估算定。
 *
 * <p>两个问题，只有第二个要调模型。还没对话时一次请求的开销（系统提示词、工具 Schema、上下文）由代码决定，
 * 这里直接量；会话在此之上涨多快取决于模型怎么做，要跑真任务、读 {@code ModelCaller} 的逐轮日志来量。</p>
 *
 * <p>关掉 RabbitMQ 监听：这里和本地其他服务共用 MySQL 和 RabbitMQ，探针消费了排队的任务就是在替别人干活。</p>
 */
@SpringBootTest(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class ContextSizingProbe {

    private static final Logger log = LoggerFactory.getLogger(ContextSizingProbe.class);
    private static final Long USER = 1L;

    @Autowired
    private ContextManager contextManager;
    @Autowired
    private SessionManager sessionManager;
    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private DocumentService documentService;
    @Autowired
    private AgentTaskService taskService;
    @Autowired
    private PromptEngineeringService promptEngineeringService;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private CheckpointStore checkpointStore;
    @Autowired
    private MicroCompactor microCompactor;
    @Autowired
    private AutoCompactor autoCompactor;
    @Autowired
    private LlmClient llmClient;
    @Value("${ai.agent.context-window-tokens}")
    private long contextWindowTokens;
    @Value("${ai.agent.compact-at-ratio}")
    private double compactAtRatio;

    /**
     * 每次请求里任何压缩都去不掉的部分。
     *
     * <p>它是任何阈值都得高过的底线，也是 {@code estimateTokens} 看不到的部分：工具 Schema 在链之外单独发送，
     * 每一轮的估算都少算了它的全部大小。</p>
     */
    @Test
    void reportsWhatOneRequestCostsBeforeAnythingIsSaid() throws Exception {
        String systemPrompt = promptEngineeringService.agentPrompt("", "").system();
        List<ModelToolDefinition> tools = toolRegistry.modelTools(toolRegistry.selectableToolNames());
        String toolSchemas = objectMapper.writeValueAsString(tools);

        String sessionId = sessionManager.ensureSession(null, USER, null, "探针");
        try {
            AgentState state = AgentState.create("probe-floor", sessionId, USER,
                    new AgentState.RunConfig("总结这篇文档", "deepseek-flash",
                            systemPrompt, toolRegistry.selectableToolNames(),
                            null, "all", 20),
                    System.currentTimeMillis());
            sessionManager.appendUser(sessionId, "probe-floor", "总结这篇文档");
            List<ChatMessage> chain = contextManager.buildMessages(state);

            log.info("FLOOR system={} chars, toolSchemas={} chars ({} tools), "
                            + "chain={} chars, estimate={} tokens",
                    systemPrompt.length(),
                    toolSchemas.length(),
                    tools.size(),
                    chain.stream().mapToInt(m -> m.content().length()).sum(),
                    contextManager.estimateTokens(chain));
            for (ChatMessage message : chain) {
                log.info("FLOOR   {} {} chars", message.getClass().getSimpleName(),
                        message.content().length());
            }
        } finally {
            sessionManager.deleteSession(sessionId, USER);
        }
    }

    /**
     * 一段长会话里缓存命中多少，以及每个任务做到最后一轮时，折叠能把链压掉多少。
     *
     * <p>全程不换环境：不挂文档，文档在提问里按标题说，第一条消息从头到尾不变。先开三个只有一个任务的
     * 新会话，量新会话第一轮的命中。再在一个会话里连着读三篇长文档，每篇通读一次、追问一次。
     * 命中率读 {@code ModelCaller} 的逐次日志。这段会话到不了窗口的压缩线，压缩不会
     * 触发，会话记录全是原文。</p>
     *
     * <p>然后在每个任务最后一次调模型的位置把会话复制一份，依次做小压缩、大压缩，跟线上
     * 走同一段代码。三条链各真发一次，读接口返回的输入 token：估算按字数折，中文、英文、
     * JSON 的偏差不一样，压掉的比例要用实数。</p>
     *
     * <p>最后把录下的会话接成过压缩线的长度，提一个真任务：线上第 1 步在那个长度上实际
     * 做了什么，看它第一轮的逐次日志；同一位置强制折叠的效果照上面的办法再量一次。</p>
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_LIVE_MODEL_TESTS", matches = "true")
    void reportsCachingAndFoldingOverALongSession() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        String.valueOf(USER), null,
                        List.of(new SimpleGrantedAuthority("user"))));

        Path fixtures = Path.of("src/test/resources/context-probe");
        String report = seed("年度经营报告", Files.readString(fixtures.resolve("long01_report.md")));
        String audit = seed("全年指标核对报告", Files.readString(fixtures.resolve("long04_report.md")));
        String manual = seed("数据口径手册", Files.readString(fixtures.resolve("long05_manual.md")));
        List<String> sessions = new ArrayList<>();
        try {
            for (String title : List.of("年度经营报告", "全年指标核对报告", "数据口径手册")) {
                sessions.add(run(null, "文档《" + title + "》一共有几章（或几节）？只回答数字。").getSessionId());
            }

            String recorded = sessionManager.ensureSession(null, USER, null, "探针-长会话");
            sessions.add(recorded);
            List<String> tasks = List.of(
                    run(recorded, "通读文档《年度经营报告》，按章列出每章的核心结论，每章一两句。"),
                    run(recorded, "第五章会员经营里提到的指标，和附录汇总表里的数值一致吗？"),
                    run(recorded, "通读文档《全年指标核对报告》，每章用一句话说明核对的结论。"),
                    run(recorded, "这篇里哪些指标和上一篇年度经营报告里的是同一个指标？"),
                    run(recorded, "通读《数据口径手册》，概括每一节规定的口径。"),
                    run(recorded, "按这本手册的口径，前两篇报告里有没有算法对不上的数字？举两个例子。"))
                    .stream().map(AgentTaskResponse::getTaskId).toList();

            // 第一个任务前面没有可折的
            for (String taskId : tasks.subList(1, tasks.size())) {
                measureFolding(recorded, taskId);
            }

            // 真聊到压缩线太慢，把录下的会话原样一遍遍接上去，过了线再提一个真任务，让第 1 步自己压
            String spliced = sessionManager.ensureSession(null, USER, null, "探针-拼接");
            sessions.add(spliced);
            List<SessionMessage> history = sessionManager.getHistoryFrom(recorded, null);
            AgentState probe = AgentState.create("probe-spliced", spliced, USER,
                    checkpointStore.load(tasks.get(0)).state().getConfig(), System.currentTimeMillis());
            for (int pass = 0; contextManager.estimateTokens(contextManager.buildMessages(probe))
                    <= contextWindowTokens * compactAtRatio; pass++) {
                copy(history, spliced, "#" + pass);
            }
            measureFolding(spliced,
                    run(spliced, "这几篇文档里，哪三个指标被提到的次数最多？").getTaskId());
        } finally {
            sessions.forEach(taskService::deleteSession);
            for (String documentId : List.of(report, audit, manual)) {
                documentService.delete(documentId, USER);
            }
        }
    }

    /**
     * 这个任务最后一次调模型时的链：原样、小压缩之后、再大压缩之后，各发一次。
     * 在复制出来的会话上做，原会话不动。
     */
    private void measureFolding(String sessionId, String taskId) {
        AgentState original = checkpointStore.load(taskId).state();
        List<SessionMessage> history = sessionManager.getHistoryFrom(sessionId, null);
        // 最后一次调模型的输入，是这个任务最后那条回复之前的全部
        int last = 0;
        for (int i = 0; i < history.size(); i++) {
            if (taskId.equals(history.get(i).getTaskId())) {
                last = i;
            }
        }

        String copy = sessionManager.ensureSession(null, USER, null, "探针-折叠");
        try {
            copy(history.subList(0, last), copy, "");
            AgentState state = AgentState.create(taskId, copy, USER, original.getConfig(),
                    System.currentTimeMillis());
            List<ChatMessage> raw = send(state, "raw");
            microCompactor.compact(state);
            send(state, "micro");
            autoCompactor.compact(state, raw);
            send(state, "folded");
        } finally {
            sessionManager.deleteSession(copy, USER);
        }
    }

    /**
     * 把消息接到另一个会话后面。线上压过的工具结果复制原文；{@code suffix} 加在任务号和
     * 调用号后面，同一段接多遍时彼此分得开。
     */
    private void copy(List<SessionMessage> messages, String target, String suffix) {
        for (SessionMessage message : messages) {
            String taskId = message.getTaskId() + suffix;
            String content = message.getArchivedContent() != null
                    ? message.getArchivedContent() : message.getContent();
            switch (message.getRole()) {
                case "user" -> sessionManager.appendUser(target, taskId, content);
                case "assistant" -> sessionManager.appendAssistant(target, taskId, content,
                        Objects.requireNonNullElse(message.getReasoning(), ""),
                        Objects.requireNonNullElse(message.getToolCalls(), List.<AssistantMessage.ToolCall>of())
                                .stream()
                                .map(call -> new AssistantMessage.ToolCall(
                                        call.id() + suffix, call.name(), call.arguments()))
                                .toList());
                default -> sessionManager.appendTool(target, taskId,
                        message.getToolCallId() + suffix, message.getToolName(), content);
            }
        }
    }

    private List<ChatMessage> send(AgentState state, String stage) {
        List<ChatMessage> chain = contextManager.buildMessages(state);
        long prompt = llmClient.complete(state.getConfig().model(), chain,
                toolRegistry.modelTools(state.getConfig().availableTools())).usage().promptTokens();
        log.info("FOLD task={} stage={} messages={} est={} prompt={}",
                state.getTaskId(), stage, chain.size(), contextManager.estimateTokens(chain), prompt);
        return chain;
    }

    private AgentTaskResponse run(String sessionId, String task) {
        AgentTaskResponse response = submitAndWait(new NewTaskRequest(task, sessionId,
                "deepseek-flash", null, null, UUID.randomUUID().toString()));
        log.info("PROBE task \"{}\" -> {} ({}) session={} prompt={} cached={} tools={}",
                task, response.getStatus(), response.getTaskId(), response.getSessionId(),
                response.getPromptTokens(), response.getCachedPromptTokens(),
                response.getSteps().stream().collect(Collectors.groupingBy(
                        AgentTaskResponse.StepResponse::toolName, TreeMap::new, Collectors.counting())));
        return response;
    }

    /** 提交后等任务停下：运行在任务线程里，提交本身立刻返回。 */
    private AgentTaskResponse submitAndWait(NewTaskRequest request) {
        String taskId = taskService.submit(request);
        while (true) {
            AgentTaskResponse response = taskService.getTask(taskId);
            if (!"running".equals(response.getStatus())) {
                return response;
            }
            try {
                Thread.sleep(1_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private String seed(String title, String markdown) {
        DocumentCreateDTO create = new DocumentCreateDTO();
        create.setTitle(title);
        create.setContent(markdown);
        DocumentVO document = documentService.create(create, USER);
        log.info("PROBE seeded {} = {} ({} chars)", title, document.getId(), markdown.length());
        return document.getId();
    }
}
