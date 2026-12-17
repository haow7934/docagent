package com.doc.agent.store;

import com.doc.agent.entity.Memory;
import com.doc.agent.entity.MemoryType;
import com.doc.agent.mapper.MemoryMapper;
import com.doc.common.exception.BusinessException;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryStoreTest {

    private final MemoryMapper memoryMapper = mock(MemoryMapper.class);
    private final MemoryStore store = new MemoryStore();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(store, "memoryMapper", memoryMapper);
        // 列名缓存平时由 mapper 扫描填，纯单测里没人填，wrapper 渲染不出 SQL。
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                Memory.class);
    }

    // 同一件事只留一条：同名写入是覆盖，不是再插一条互相矛盾的。
    @Test
    void rememberOverwritesTheEntryOfTheSameName() {
        Memory existing = memory("summary-length", "摘要一律 100 字内");
        existing.setId(3L);
        when(memoryMapper.selectOne(any())).thenReturn(existing);

        store.remember(memory("summary-length", "摘要一律 200 字内"));

        verify(memoryMapper).updateById(any(Memory.class));
        verify(memoryMapper, never()).insert(any());
        assertThat(existing.getContent()).isEqualTo("摘要一律 200 字内");
    }

    @Test
    void rememberInsertsANewName() {
        when(memoryMapper.selectOne(any())).thenReturn(null);
        when(memoryMapper.selectCount(any())).thenReturn(0L);

        store.remember(memory("no-legal-edits", "legal 分类的文档不要改"));

        verify(memoryMapper).insert(any(Memory.class));
    }

    // 写满了报错，不悄悄淘汰——丢掉一条约束是安全问题。
    @Test
    void rememberRefusesOnceTheTypeIsFull() {
        when(memoryMapper.selectOne(any())).thenReturn(null);
        when(memoryMapper.selectCount(any()))
                .thenReturn((long) MemoryStore.MAX_PER_TYPE);

        assertThatThrownBy(() -> store.remember(memory("x", "y")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("上限");
        verify(memoryMapper, never()).insert(any());
    }

    // 超出 prompt 预算时按背景信息、用户身份、偏好的顺序整类丢，够放了就停。
    @Test
    void forRunDropsWholeTypesInOrderUntilTheRestFits() {
        // 四类各 1500 字：丢一类还有 4500 字，丢两类剩 3000 字，放得下
        givenOneMemoryOfEachType("字".repeat(1500));

        assertThat(store.forRun(1L, "doc-1"))
                .containsOnlyKeys(MemoryType.PREFERENCE, MemoryType.CONSTRAINT);
    }

    // 约束自己就超了预算也不丢。
    @Test
    void forRunNeverDropsConstraints() {
        givenOneMemoryOfEachType("字".repeat(MemoryStore.MAX_PROMPT_CHARS + 1));

        assertThat(store.forRun(1L, "doc-1")).containsOnlyKeys(MemoryType.CONSTRAINT);
    }

    private void givenOneMemoryOfEachType(String content) {
        when(memoryMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(
                typed("c1", MemoryType.CONSTRAINT, content),
                typed("b1", MemoryType.BACKGROUND, content),
                typed("u1", MemoryType.PROFILE, content),
                typed("f1", MemoryType.PREFERENCE, content)
        ));
    }

    /**
     * 没挂文档的 run 也要拼得出 SQL。条件挂在里层 eq 上时 or 照样拼出来，括号里
     * 是空的；mapper 在单测里是 mock 的，这种错只有真库会报。
     */
    @Test
    void forRunBuildsValidSql() {
        when(memoryMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        store.forRun(1L, null);
        store.forRun(1L, "doc-1");

        ArgumentCaptor<LambdaQueryWrapper<Memory>> wrappers =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(memoryMapper, times(2)).selectList(wrappers.capture());
        assertThat(wrappers.getAllValues().get(0).getSqlSegment())
                .doesNotContain("OR )")
                .doesNotContain("document_id =");
        assertThat(wrappers.getAllValues().get(1).getSqlSegment())
                .doesNotContain("OR )")
                .contains("document_id =");
    }

    @Test
    void forgetReportsWhetherAnythingWasRemoved() {
        when(memoryMapper.delete(any())).thenReturn(0);
        assertThat(store.forget(1L, "nope")).isFalse();

        when(memoryMapper.delete(any())).thenReturn(1);
        assertThat(store.forget(1L, "gone")).isTrue();
    }

    private Memory memory(String name, String content) {
        return typed(name, MemoryType.PREFERENCE, content);
    }

    private Memory typed(String name, MemoryType type, String content) {
        Memory memory = new Memory();
        memory.setUserId(1L);
        memory.setName(name);
        memory.setType(type.name());
        memory.setContent(content);
        return memory;
    }
}
