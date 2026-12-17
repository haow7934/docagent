package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.client.CollabClient;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 在文档里按正则搜索，返回命中的位置、所在的标题和命中处前后的原文。
 *
 * <p>长文档里要找的往往只是一处：某一节、某句话、某个词出现在哪。先搜到位置，再用
 * {@code document_read} 从那里读，不用从头一段段往后翻。位置和 {@code document_read} 是同一套，
 * 返回的原文可以直接作为 {@code replace_text} 的 {@code old}。</p>
 *
 * <p>正则是模型写的，嵌套的量词在长文本上会回溯很久，工具执行又没有超时：匹配时每读一个字
 * 都看一眼时限，超时就报错，让模型换个写法。</p>
 */
@Component
public class DocumentSearchTool implements AgentTool<DocumentSearchArgs> {

    private static final int MAX_MATCHES = 20;
    /** 命中前后各留这么多字 */
    private static final int CONTEXT_CHARS = 40;
    /** 命中本身很长（比如 .*）时，原文只留开头这么多字 */
    private static final int MAX_TEXT_CHARS = 200;
    private static final Duration TIME_LIMIT = Duration.ofSeconds(1);
    private static final Pattern HEADING = Pattern.compile("^#{1,6} .*$", Pattern.MULTILINE);

    @Autowired
    private CollabClient collab;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_search")
                .desc("在业务文档里按正则搜索，返回从 offset 往后的命中总数 total 和前 " + MAX_MATCHES + " 处命中，"
                        + "每处有位置 offset（和 document_read 的一样）、所在的标题行 heading、命中处前后的原文 text。"
                        + "不区分大小写；^ 和 $ 匹配每一行的开头和结尾；. ( ) [ ] ? * + 要找它本身时前面加 \\。"
                        + "列出全部标题用 ^#{1,6} （末尾有一个空格）。"
                        + "命中超过 " + MAX_MATCHES + " 处时，把 offset 设成最后一处的 offset 加一接着搜。")
                .args(DocumentSearchArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(DocumentSearchArgs args, AgentState state) {
        Map<String, Object> view =
                collab.read(args.documentId(), state.getUserId(), 1, Integer.MAX_VALUE);
        if (view.get("error") != null) {
            return AgentToolResult.error("document_search", String.valueOf(view.get("error")));
        }
        String markdown = String.valueOf(view.getOrDefault("markdown", ""));

        Pattern pattern;
        try {
            pattern = Pattern.compile(args.pattern(),
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);
        } catch (PatternSyntaxException e) {
            return AgentToolResult.error("document_search", "pattern 不是合法的正则：" + e.getDescription());
        }

        TreeMap<Integer, String> headings = new TreeMap<>();
        Matcher heading = HEADING.matcher(markdown);
        while (heading.find()) {
            headings.put(heading.start(), heading.group());
        }

        List<Map<String, Object>> matches = new ArrayList<>();
        int total = 0;
        Matcher matcher = pattern.matcher(new Deadline(markdown, System.nanoTime() + TIME_LIMIT.toNanos()));
        try {
            // find(start) 从整篇的这个位置开始找，^ 仍然只认真正的行首
            for (boolean found = matcher.find(Math.min(args.offset(), markdown.length() + 1) - 1);
                 found; found = matcher.find()) {
                total++;
                if (matches.size() < MAX_MATCHES) {
                    matches.add(match(markdown, headings, matcher.start(), matcher.end()));
                }
            }
        } catch (TimedOut e) {
            return AgentToolResult.error("document_search",
                    "这个正则 " + TIME_LIMIT.toSeconds() + " 秒内没有搜完，换一个更简单的写法");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", args.documentId());
        data.put("total", total);
        data.put("matches", matches);
        return AgentToolResult.success("document_search", "文档搜索完成: " + args.documentId(), data);
    }

    /**
     * 一处命中。原文在命中所在的行里往前、往后各留 {@link #CONTEXT_CHARS} 个字，不把一个字的两半拆开；
     * 命中的行本身就是标题时不再给 heading。
     */
    private static Map<String, Object> match(String markdown, TreeMap<Integer, String> headings,
                                             int start, int end) {
        int lineStart = markdown.lastIndexOf('\n', start - 1) + 1;
        int lineEnd = markdown.indexOf('\n', end);
        lineEnd = lineEnd < 0 ? markdown.length() : lineEnd;
        int from = markdown.offsetByCodePoints(start,
                -Math.min(CONTEXT_CHARS, markdown.codePointCount(lineStart, start)));
        int to = markdown.offsetByCodePoints(end,
                Math.min(CONTEXT_CHARS, markdown.codePointCount(end, lineEnd)));
        if (to - from > MAX_TEXT_CHARS) {
            to = markdown.offsetByCodePoints(from, markdown.codePointCount(from, from + MAX_TEXT_CHARS));
        }

        Map<String, Object> match = new LinkedHashMap<>();
        match.put("offset", start + 1);
        Map.Entry<Integer, String> section = headings.floorEntry(lineStart);
        if (section != null && section.getKey() != lineStart) {
            match.put("heading", section.getValue());
        }
        match.put("text", markdown.substring(from, to));
        return match;
    }

    /** 匹配读每一个字都经过这里，回溯得再久也在一个字一个字地读，所以在这里看时限。 */
    private record Deadline(CharSequence text, long deadline) implements CharSequence {

        @Override
        public char charAt(int index) {
            if (System.nanoTime() > deadline) {
                throw new TimedOut();
            }
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Deadline(text.subSequence(start, end), deadline);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    private static final class TimedOut extends RuntimeException {
    }
}

record DocumentSearchArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId,
        @JsonPropertyDescription("Java 正则，不区分大小写") @NotBlank String pattern,
        @JsonPropertyDescription("从第几个字开始搜，从 1 开始，默认 1") @Min(1) Integer offset) {

    DocumentSearchArgs {
        if (offset == null) {
            offset = 1;
        }
    }
}
