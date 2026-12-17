package com.nageoffer.ai.tinyagent.agent;

import java.util.List;
import java.util.Map;

/**
 * 运行期事件监听器：供 Web 层把 Agent 内部过程实时转成 SSE 事件。
 * 所有方法默认空实现，不影响原有控制台 Demo 的行为。
 */
public interface AgentEventListener {

    default void onThought(int step, String content) {
    }

    default void onAction(int step, String tool, String args, String status, long latencyMs) {
    }

    default void onObservation(int step, String tool, String result, boolean folded) {
    }

    default void onSkill(String name, List<String> tools) {
    }

    default void onPlan(List<Map<String, Object>> steps, int replanCount) {
    }

    default void onPlanStep(int stepId, String status, String result, List<Map<String, Object>> steps) {
    }

    default void onAgentStart(String agent, String title) {
    }

    default void onAgentResult(String agent, String status, String summary, Map<String, String> facts) {
    }

    default void onContext(Map<String, Object> context) {
    }
}
