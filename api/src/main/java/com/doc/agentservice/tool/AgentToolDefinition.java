package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;

/**
 * 一个工具的定义：名字、描述、参数 record，以及服务端围绕它执行的策略。
 *
 * <p>发给模型的是描述和由 {@code argsType} 生成的 JSON Schema。两个标记只给服务端用，不发给模型：
 * {@code requiresApproval} 在调用前停下等用户确认，{@code readOnly} 让调用和其他只读调用一起跑。
 * 只有服务端必须在调用<em>之前</em>分支、又没法从结果判断时才加标记；只是需要用户回答的工具不用标记，
 * 返回 {@code needsAnswer} 就行。</p>
 */
@Getter
public class AgentToolDefinition {

    private final String name;
    private final String description;
    /** 参数的 record：发给模型的 Schema 从它生成，网关按它转换和校验 */
    @JsonIgnore
    private final Class<?> argsType;
    private final boolean requiresApproval;
    @JsonIgnore
    private final boolean readOnly;

    private AgentToolDefinition(Builder builder) {
        this.name = builder.name;
        this.description = builder.description;
        this.argsType = builder.argsType;
        this.requiresApproval = builder.requiresApproval;
        this.readOnly = builder.readOnly;
    }

    /** 在工具自己的类里声明定义。 */
    public static Builder tool(String name) {
        return new Builder(name);
    }

    /** 按工具自己的声明组装定义。 */
    public static final class Builder {

        private final String name;
        private String description = "";
        private Class<?> argsType;
        private boolean requiresApproval;
        private boolean readOnly;

        private Builder(String name) {
            this.name = name;
        }

        /** 告诉模型这个工具做什么。 */
        public Builder desc(String description) {
            this.description = description;
            return this;
        }

        /** 参数是这个 record：字段上的注解就是发给模型的 Schema 和服务端的校验。 */
        public Builder args(Class<?> argsType) {
            this.argsType = argsType;
            return this;
        }

        /**
         * 运行在这个工具执行前停下，用户审批这次调用后才执行。
         *
         * <p>由工具自己声明而不是查策略表，加工具只改一处；用表的话新工具会漏登记，而漏登记只能当作放行。</p>
         */
        public Builder requiresApproval() {
            this.requiresApproval = true;
            return this;
        }

        /**
         * 不改动任何内容：同一轮里和其他只读调用一起执行。不标的按写处理，按模型给出的顺序
         * 一个一个执行，漏标只会慢一点。
         */
        public Builder readOnly() {
            this.readOnly = true;
            return this;
        }

        public AgentToolDefinition build() {
            return new AgentToolDefinition(this);
        }
    }
}
