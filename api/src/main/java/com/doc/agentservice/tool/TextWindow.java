package com.doc.agentservice.tool;

/**
 * 长文本里的一段：从第 {@code from} 个字符到第 {@code to} 个（从 1 开始，含两端）。
 * document_read 和 tool_result_read 都按它分段读。
 */
record TextWindow(int from, int to, int total, String text) {

    /** 从第 offset 个字符开始，最多 limit 个；不把一个字的两半拆开。 */
    static TextWindow of(String whole, int offset, int limit) {
        int from = Math.min(offset, whole.length() + 1);
        int to = Math.min(from - 1 + limit, whole.length());
        if (to > from && to < whole.length() && Character.isHighSurrogate(whole.charAt(to - 1))) {
            to--;
        }
        return new TextWindow(from, to, whole.length(), whole.substring(from - 1, to));
    }

    boolean truncated() {
        return to < total;
    }
}
