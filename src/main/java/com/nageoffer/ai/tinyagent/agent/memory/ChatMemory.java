package com.nageoffer.ai.tinyagent.agent.memory;

import java.util.List;

public interface ChatMemory {

    void add(ChatMessage message);

    List<ChatMessage> messages();

    void clear();
}
