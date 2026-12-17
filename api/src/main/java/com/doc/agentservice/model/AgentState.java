package com.doc.agentservice.model;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.context.TokenUsage;
import lombok.Getter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次 Agent 运行的工作状态。
 *
 * <p>故意做成可变的：一次运行要推进很多次，值类型每推进一次都得整个重建。
 * 冻结后的形态是 {@link Checkpoint}，它复制这个对象，不共享。</p>
 *
 * <p>这里没有随运行变长的东西：消息链在会话记录里，不复制进来；产物只记引用不记内容。
 * 所以每轮整份重写快照是安全的。</p>
 *
 * <p>Jackson 直接读写字段，不用为了持久化加 setter。所有修改都走方法，保证状态机一致。</p>
 */
// 用 @Getter 不用 @Data：setter 会让调用方绕过方法改动状态机，生成的 equals 会去判断两个 checkpoint 是不是同一次运行
@Getter
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.ANY,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE)
public class AgentState {

    private String taskId;
    private String sessionId;
    private Long userId;

    private RunConfig config;

    private TaskStatus status;
    private String stoppedReason;

    private Budget budget;

    private String answer;
    private List<Artifact> artifacts = new ArrayList<>();

    private List<Pending> pendingInteractions = new ArrayList<>();
    private String lastError;

    /**
     * 正在失败的调用：键是工具名加参数原文（同一个工具、同样的参数算同一个调用，调用 id 每次都不同，不看它），
     * 值是连续失败的次数，被拦下不执行的那次也算。成功一次就删掉，所以不随运行变长。
     * 只在运行自己的线程上读写。
     */
    private Map<String, Integer> failingCalls = new HashMap<>();

    private long startedAt;
    private Long cancelledAt;

    /**
     * 启动当前这次运行的那次提交的幂等键。同一个键再提交，就是客户端在重连，
     * 接上这次运行，不再开一次新的。
     */
    private String runKey;

    /** 给 Jackson 用，它直接填字段。业务代码走 {@link #create}。 */
    public AgentState() {
    }

    public static AgentState create(String taskId,
                                    String sessionId,
                                    Long userId,
                                    RunConfig config,
                                    long startedAt) {
        AgentState state = new AgentState();
        state.taskId = taskId;
        state.sessionId = sessionId;
        state.userId = userId;
        state.config = config;
        state.status = TaskStatus.RUNNING;
        state.budget = Budget.empty();
        state.startedAt = startedAt;
        return state;
    }

    /** 交出副本，读的一方改不了运行自己的列表。 */
    public List<Artifact> getArtifacts() {
        return List.copyOf(artifacts);
    }

    /**
     * 当前这批里需要用户处理的调用，收集到一起，一批只打断用户一次。
     * 只有 {@link TaskStatus#WAITING_USER} 时非空。
     */
    public List<Pending> getPendingInteractions() {
        return List.copyOf(pendingInteractions);
    }

    /**
     * 停下等用户，列出这批里所有需要用户处理的调用。暂停是唯一可能等上几小时的地方，所以一批最多停一次。
     */
    public void pause(List<Pending> interactions) {
        require(TaskStatus.RUNNING, "pause");
        status = TaskStatus.WAITING_USER;
        pendingInteractions = new ArrayList<>(interactions);
    }

    /** 恢复暂停的运行；用户的回答和批准调用方已经取走了。 */
    public void resume() {
        require(TaskStatus.WAITING_USER, "resume");
        status = TaskStatus.RUNNING;
        pendingInteractions = new ArrayList<>();
    }

    public void finish(StopReason reason) {
        if (status.terminal()) {
            throw new IllegalStateException(
                    "task " + taskId + " already finished as " + status);
        }
        status = reason.status();
        pendingInteractions = new ArrayList<>();
        stoppedReason = reason.code();
        if (status == TaskStatus.CANCELLED && cancelledAt == null) {
            cancelledAt = System.currentTimeMillis();
        }
    }

    public void chargeModelCall(TokenUsage spent) {
        budget = budget.withModelCall(spent);
    }

    public void chargeToolCall() {
        budget = budget.withToolCall();
    }

    public void setAnswer(String answer) {
        this.answer = answer;
    }

    /** 记下启动这次运行的提交，见 {@link #runKey}。 */
    public void claimRun(String runKey) {
        this.runKey = runKey;
    }

    public void recordError(String lastError) {
        this.lastError = lastError;
    }

    /** 记下一个调用的结果：失败就给这个调用记一次，成功就删掉它的记录。 */
    public void recordToolResult(AssistantMessage.ToolCall call, AgentToolResult result) {
        if (result.failed()) {
            failingCalls.merge(callKey(call), 1, Integer::sum);
        } else {
            failingCalls.remove(callKey(call));
        }
    }

    /** 这个调用连续失败了几次，没在失败就是 0。 */
    public int failuresOf(AssistantMessage.ToolCall call) {
        return failingCalls.getOrDefault(callKey(call), 0);
    }

    /** 工具名按函数名的写法不带空格，用空格隔开参数不会撞键。 */
    private static String callKey(AssistantMessage.ToolCall call) {
        return call.name() + " " + call.arguments();
    }

    /** 记下一个产物的引用。 */
    public void recordArtifact(Artifact artifact) {
        artifacts.add(artifact);
    }

    public boolean budgetExhausted() {
        return budget.exhausted(config);
    }

    public void validate() {
        if (taskId == null || taskId.isBlank()) {
            throw new IllegalStateException("taskId must not be blank");
        }
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalStateException("sessionId must not be blank");
        }
        if (config == null || status == null || budget == null) {
            throw new IllegalStateException("state is incomplete: " + taskId);
        }
        if ((status == TaskStatus.WAITING_USER) == pendingInteractions.isEmpty()) {
            throw new IllegalStateException(
                    "pending interactions exist exactly while WAITING_USER, violated by task "
                            + taskId);
        }
    }

    public AgentState copy() {
        AgentState copy = new AgentState();
        copy.taskId = taskId;
        copy.sessionId = sessionId;
        copy.userId = userId;
        copy.config = config;
        copy.status = status;
        copy.stoppedReason = stoppedReason;
        copy.budget = budget;
        copy.answer = answer;
        copy.artifacts = new ArrayList<>(artifacts);
        copy.pendingInteractions = new ArrayList<>(pendingInteractions);
        copy.lastError = lastError;
        copy.failingCalls = new HashMap<>(failingCalls);
        copy.startedAt = startedAt;
        copy.cancelledAt = cancelledAt;
        copy.runKey = runKey;
        return copy;
    }

    private void require(TaskStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException(
                    "cannot " + action + " task " + taskId + " while " + status);
        }
    }

    /**
     * 运行到了哪个阶段。不记运行中走到第几步：那在消息记录里，也不会从一轮中间续接。
     */
    public enum TaskStatus {
        RUNNING,
        /** 停下等用户审批或回答 */
        WAITING_USER,
        SUCCEEDED,
        FAILED,
        CANCELLED;

        public boolean terminal() {
            return this == SUCCEEDED || this == FAILED || this == CANCELLED;
        }
    }

    /**
     * 运行开始时定下的设置。
     *
     * <p>只存解析好的值：续接时重新取默认值，就会按今天的配置去跑当初按旧配置写下的消息链；
     * 工具集中间缩小了，链上就会留着模型已经不知道的工具的调用。</p>
     *
     * <p>上限放在这里而不是计数器旁边，调高配置不会放宽已经在跑的运行。</p>
     */
    public record RunConfig(
            String goal,
            String model,
            String systemPrompt,
            /** 工作区和记忆，排在系统提示词和工具定义之后的第一条消息；子 Agent 没有，为空 */
            String context,
            List<String> availableTools,
            /** 这次运行操作的文档，会话之后换了文档也不变 */
            String documentId,
            String workspace,
            int maxIterations
    ) {
        public RunConfig {
            if (goal == null || goal.isBlank()) {
                throw new IllegalArgumentException("goal must not be blank");
            }
            if (model == null || model.isBlank()) {
                throw new IllegalArgumentException(
                        "model must be resolved before it is frozen");
            }
            if (systemPrompt == null || systemPrompt.isBlank()) {
                throw new IllegalArgumentException(
                        "systemPrompt must be resolved before it is frozen");
            }
            if (!"all".equals(workspace) && !"current".equals(workspace)) {
                throw new IllegalArgumentException(
                        "workspace must be all or current, was " + workspace);
            }
            if ("current".equals(workspace)
                    && (documentId == null || documentId.isBlank())) {
                throw new IllegalArgumentException(
                        "workspace current needs the document it is current on");
            }
            if (maxIterations <= 0) {
                throw new IllegalArgumentException("maxIterations must be positive");
            }
            availableTools = availableTools == null
                    ? List.of() : List.copyOf(availableTools);
            // 早于这个字段的任务记录里没有它
            context = context == null ? "" : context;
        }

        /** 没有任务上下文的运行，比如子 Agent。 */
        public RunConfig(String goal, String model, String systemPrompt, List<String> availableTools,
                         String documentId, String workspace, int maxIterations) {
            this(goal, model, systemPrompt, "", availableTools, documentId, workspace, maxIterations);
        }
    }

    /**
     * 这次运行用掉的预算。只限制轮数；工具调用次数和 token 用量只统计，用来展示。
     */
    public record Budget(int iterationsUsed, int toolCallsUsed, TokenUsage usage) {
        public Budget {
            if (iterationsUsed < 0 || toolCallsUsed < 0) {
                throw new IllegalArgumentException("counters must not be negative");
            }
            usage = usage == null ? TokenUsage.zero() : usage;
        }

        public static Budget empty() {
            return new Budget(0, 0, TokenUsage.zero());
        }

        public Budget withModelCall(TokenUsage spent) {
            return new Budget(iterationsUsed + 1, toolCallsUsed, usage.plus(spent));
        }

        public Budget withToolCall() {
            return new Budget(iterationsUsed, toolCallsUsed + 1, usage);
        }

        public boolean exhausted(RunConfig config) {
            return iterationsUsed >= config.maxIterations();
        }
    }

    /**
     * 运行产物的引用。
     *
     * <p>在这里累积，不从链上的工具结果读回来：旧结果被大压缩成摘要后，里面的 id 不能跟着丢。</p>
     *
     * @param kind {@code ref} 是哪种引用，如 {@code documentId}
     * @param ref  引用本身，不放内容
     * @param name 给用户看的名称
     */
    public record Artifact(String kind, String ref, String name) {
        public Artifact {
            if (kind == null || kind.isBlank()) {
                throw new IllegalArgumentException("artifact kind must not be blank");
            }
            if (ref == null || ref.isBlank()) {
                throw new IllegalArgumentException("artifact ref must not be blank");
            }
        }
    }

    /**
     * 暂停的运行在等什么、等到什么能接着跑。
     *
     * <p>不存问题文本和参数：都在运行停下的那次工具调用里，会话记录已经有了。只存续接时从那里读不到的。</p>
     */
    public record Pending(
            Kind kind,
            /** 运行停在的那次调用，用户回答或批准的就是它 */
            String toolCallId,
            /** 用户的回答写进会话记录时要用。 */
            String toolName
    ) {
        public Pending {
            if (kind == null) {
                throw new IllegalArgumentException("kind must not be null");
            }
            if (toolCallId == null || toolCallId.isBlank()) {
                throw new IllegalArgumentException("toolCallId must not be blank");
            }
        }

        public static Pending approval(String toolCallId, String toolName) {
            return new Pending(Kind.APPROVAL, toolCallId, toolName);
        }

        public static Pending askUser(String toolCallId, String toolName) {
            return new Pending(Kind.ASK_USER, toolCallId, toolName);
        }

        public enum Kind {
            /** 有破坏性的工具，执行前要用户确认 */
            APPROVAL,
            /** 运行向用户提问，回答写成工具结果 */
            ASK_USER
        }
    }
}
