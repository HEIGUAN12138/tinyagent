package com.nageoffer.ai.tinyagent.support;

import com.nageoffer.ai.tinyagent.agent.memory.ChatMemory;
import com.nageoffer.ai.tinyagent.agent.memory.ChatMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 基于会话记录的对话记忆：
 * - messages() 回放：长期记忆（system）+ 历史 user/assistant + 本轮 user
 * - add()：仅把 assistant 最终答复持久化到会话（user 消息由控制器提前写入）
 */
public class WebChatMemory implements ChatMemory {

    private final List<ChatMessage> history;
    private final List<ChatMessage> buffer = new ArrayList<>();
    private final String memorySystemMessage;
    private final Consumer<ChatMessage> onAssistant;

    public WebChatMemory(List<ChatMessage> history, String memorySystemMessage,
                         Consumer<ChatMessage> onAssistant) {
        this.history = history == null ? List.of() : history;
        this.memorySystemMessage = memorySystemMessage;
        this.onAssistant = onAssistant;
    }

    @Override
    public void add(ChatMessage message) {
        buffer.add(message);
        if (message.role() == ChatMessage.Role.ASSISTANT && message.content() != null
                && onAssistant != null) {
            onAssistant.accept(message);
        }
    }

    @Override
    public List<ChatMessage> messages() {
        List<ChatMessage> all = new ArrayList<>();
        if (memorySystemMessage != null && !memorySystemMessage.isBlank()) {
            all.add(ChatMessage.system(memorySystemMessage));
        }
        all.addAll(history);
        all.addAll(buffer);
        return all;
    }

    @Override
    public void clear() {
        buffer.clear();
    }
}
