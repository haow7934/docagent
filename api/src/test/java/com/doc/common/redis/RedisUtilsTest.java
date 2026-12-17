package com.doc.common.redis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisUtilsTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private RedisUtils redisUtils;

    @BeforeEach
    void inject() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        redisUtils = new RedisUtils(redisTemplate, new ObjectMapper());
    }

    // 存进去的 JSON 能按原来的样子读回来，过期时间交给 Redis。
    @Test
    void readsBackWhatItStored() {
        redisUtils.set("k", Map.of("title", "示例", "size", 3), Duration.ofMinutes(5));

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(values).set(eq("k"), json.capture(), eq(Duration.ofMinutes(5)));
        when(values.get("k")).thenReturn(json.getValue());

        JsonNode read = redisUtils.get("k", JsonNode.class);
        assertThat(read.path("title").asText()).isEqualTo("示例");
        assertThat(read.path("size").asInt()).isEqualTo(3);
    }

    @Test
    void returnsNullWhenTheKeyIsMissing() {
        assertThat(redisUtils.get("missing", JsonNode.class)).isNull();
    }
}
