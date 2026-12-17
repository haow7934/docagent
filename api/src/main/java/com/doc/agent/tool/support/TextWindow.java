package com.doc.agent.tool.support;

import java.util.Map;

/**
 * 长文本里的一段：从第 {@code from} 个字符到第 {@code to} 个（从 1 开始，含两端）。
 * document_read、tool_result_read 和 web_fetch 都按它分段读，参数和返回的字段一样。
 */
public record TextWindow(int from, int to, int total, String text) {

    // 从第 offset 个字符开始，最多 limit 个；limit 为空或超过单次上限 max 时取 max。不把一个字的两半拆开。
    public static TextWindow of(String whole, int offset, Integer limit, int max) {
        int length = max;
        if (limit != null && limit < max) {
            length = limit;
        }
        int from = Math.min(offset, whole.length() + 1);
        int to = Math.min(from - 1 + length, whole.length());
        if (to > from && to < whole.length() && Character.isHighSurrogate(whole.charAt(to - 1))) {
            to--;
        }
        return new TextWindow(from, to, whole.length(), whole.substring(from - 1, to));
    }

    // 写进工具结果：位置、总长、后面是否还有，这一段的原文放在 textKey 下。
    public void putInto(Map<String, Object> data, String textKey) {
        data.put("from", from);
        data.put("to", to);
        data.put("total", total);
        data.put("truncated", to < total);
        data.put(textKey, text);
    }
}
