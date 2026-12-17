package com.doc.agentservice.context;

/**
 * 一次或多次模型调用的用量。
 *
 * <p>故意不存费用：费用由这些数和模型单价算出，存进来就把会变的单价写死了。</p>
 *
 * <p>{@code cachedPromptTokens} 是 {@code promptTokens} 的一部分，不是另加的：命中缓存的输入模型服务照样要读，
 * 只是更便宜。单独记它，是因为只有两者的比例能看出改了链的拼法之后前缀是保住了还是被改写了，总数里看不出来。</p>
 */
public record TokenUsage(long promptTokens,
                         long cachedPromptTokens,
                         long completionTokens) {

    public static TokenUsage zero() {
        return new TokenUsage(0L, 0L, 0L);
    }

    public TokenUsage plus(TokenUsage other) {
        return new TokenUsage(
                promptTokens + other.promptTokens(),
                cachedPromptTokens + other.cachedPromptTokens(),
                completionTokens + other.completionTokens());
    }
}
