package com.nageoffer.ai.tinyagent.agent;

import java.util.List;

public record ChatResponse(String content, List<ToolCallInfo> toolCalls, String finishReason) {

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}
