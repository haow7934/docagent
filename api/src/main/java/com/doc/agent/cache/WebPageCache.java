package com.doc.agent.cache;

import com.doc.common.redis.RedisUtils;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;

// 按网址缓存整页内容，分段读取时复用同一份正文。
@Component
@RequiredArgsConstructor
public class WebPageCache {

    private static final String KEY_PREFIX = "web-page:";
    private static final Duration TTL = Duration.ofMinutes(30);

    private final RedisUtils redisUtils;

    public JsonNode get(String url) {
        return redisUtils.get(KEY_PREFIX + url, JsonNode.class);
    }

    public void put(String url, JsonNode page) {
        redisUtils.set(KEY_PREFIX + url, page, TTL);
    }
}
