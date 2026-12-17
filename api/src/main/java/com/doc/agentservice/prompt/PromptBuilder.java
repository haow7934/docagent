package com.doc.agentservice.prompt;

import java.util.StringJoiner;

/** 按顺序拼提示词的各段：段名当标签把内容包起来，内容为空的段跳过。 */
public class PromptBuilder {

    private final StringJoiner prompt = new StringJoiner("\n\n");

    public PromptBuilder pipe(String name, String content) {
        if (!content.isBlank()) {
            prompt.add("<" + name + ">\n" + content.strip() + "\n</" + name + ">");
        }
        return this;
    }

    public String build() {
        return prompt.toString();
    }
}
