package com.doc.agent.store;

import com.doc.agent.entity.Memory;
import com.doc.agent.entity.MemoryType;
import com.doc.agent.mapper.MemoryMapper;
import com.doc.common.exception.BusinessException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

// 用户记忆的读写。每类的条数上限在这里把关，写满了报错而不是悄悄淘汰。
@Component
public class MemoryStore {

    static final int MAX_PER_TYPE = 20;
    static final int MAX_PROMPT_CHARS = 4000;
    private static final List<MemoryType> TRIM_ORDER =
            List.of(MemoryType.BACKGROUND, MemoryType.PROFILE, MemoryType.PREFERENCE);

    @Autowired
    private MemoryMapper memoryMapper;

    /**
     * 本次 run 该看到的：全局条目 + 属于这篇文档的条目，按 type 分组。
     *
     * <p>总量超 {@link #MAX_PROMPT_CHARS} 时按 BACKGROUND→PROFILE→PREFERENCE 的顺序丢，
     * CONSTRAINT 永不丢：禁令被悄悄裁掉是安全问题。</p>
     */
    public Map<MemoryType, List<Memory>> forRun(Long userId, String documentId) {
        // 条件挂在 or 上，不是挂在里面的 eq 上：挂在 eq 上时 or 照样会拼出来，
        // 括号里却是空的，出来的是 (document_id IS NULL OR )。
        boolean scoped = documentId != null && !documentId.isBlank();
        List<Memory> all = memoryMapper.selectList(new LambdaQueryWrapper<Memory>()
                .eq(Memory::getUserId, userId)
                .and(q -> q.isNull(Memory::getDocumentId)
                        .or(scoped, w -> w.eq(Memory::getDocumentId, documentId)))
                .orderByAsc(Memory::getId));

        Map<MemoryType, List<Memory>> grouped = new EnumMap<>(MemoryType.class);
        for (Memory memory : all) {
            grouped.computeIfAbsent(MemoryType.of(memory.getType()),
                    type -> new ArrayList<>()).add(memory);
        }
        trimToPromptBudget(grouped);
        return grouped;
    }

    private void trimToPromptBudget(Map<MemoryType, List<Memory>> grouped) {
        for (MemoryType type : TRIM_ORDER) {
            if (renderedChars(grouped) <= MAX_PROMPT_CHARS) {
                return;
            }
            grouped.remove(type);
        }
    }

    private int renderedChars(Map<MemoryType, List<Memory>> grouped) {
        return grouped.values().stream()
                .flatMap(List::stream)
                .mapToInt(memory -> memory.getName().length() + memory.getContent().length())
                .sum();
    }

    public List<Memory> listAll(Long userId) {
        return memoryMapper.selectList(new LambdaQueryWrapper<Memory>()
                .eq(Memory::getUserId, userId)
                .orderByAsc(Memory::getId));
    }

    // name 已存在则覆盖，否则新增——同一件事只留一条，不留两条互相矛盾的。
    public Memory remember(Memory memory) {
        Memory existing = findByName(memory.getUserId(), memory.getName());
        if (existing != null) {
            existing.setType(memory.getType());
            existing.setContent(memory.getContent());
            existing.setDocumentId(memory.getDocumentId());
            existing.setSourceTaskId(memory.getSourceTaskId());
            memoryMapper.updateById(existing);
            return existing;
        }
        assertUnderTypeLimit(memory.getUserId(), memory.getType());
        memoryMapper.insert(memory);
        return memory;
    }

    // 是否真删掉了一条
    public boolean forget(Long userId, String name) {
        return memoryMapper.delete(new LambdaQueryWrapper<Memory>()
                .eq(Memory::getUserId, userId)
                .eq(Memory::getName, name)) > 0;
    }

    private Memory findByName(Long userId, String name) {
        return memoryMapper.selectOne(new LambdaQueryWrapper<Memory>()
                .eq(Memory::getUserId, userId)
                .eq(Memory::getName, name));
    }

    private void assertUnderTypeLimit(Long userId, String type) {
        long count = memoryMapper.selectCount(new LambdaQueryWrapper<Memory>()
                .eq(Memory::getUserId, userId)
                .eq(Memory::getType, type));
        if (count >= MAX_PER_TYPE) {
            throw new BusinessException(
                    "该类记忆已达 " + MAX_PER_TYPE + " 条上限，请先删除不再需要的条目");
        }
    }
}
