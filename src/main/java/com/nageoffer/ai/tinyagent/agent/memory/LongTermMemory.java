package com.nageoffer.ai.tinyagent.agent.memory;

import java.util.List;

public interface LongTermMemory {

    void save(MemoryEntry entry);

    List<MemoryEntry> retrieve(String userId, String query, int topK);

    void delete(String key);
}
