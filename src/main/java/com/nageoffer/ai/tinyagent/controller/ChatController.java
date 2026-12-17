package com.nageoffer.ai.tinyagent.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nageoffer.ai.tinyagent.service.ChatService;
import jakarta.annotation.PreDestroy;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 对话接口：POST /api/chat/stream（SSE，前端使用）与 POST /api/chat（同步 JSON）。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    private String str(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : value.toString();
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody Map<String, Object> body) {
        SseEmitter emitter = new SseEmitter(0L);
        executor.execute(() -> {
            try {
                ChatService.EventSink sink = ev -> {
                    try {
                        emitter.send(SseEmitter.event().data(mapper.writeValueAsString(ev)));
                    } catch (Exception e) {
                        throw new IllegalStateException("SSE 连接已断开", e);
                    }
                };
                chatService.run(str(body, "sessionId"), str(body, "userId"),
                        str(body, "message"), str(body, "mode"), sink);
                emitter.complete();
            } catch (Throwable t) {
                try {
                    emitter.completeWithError(t);
                } catch (Exception ignored) {
                }
            }
        });
        return emitter;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> chat(@RequestBody Map<String, Object> body) {
        try {
            ChatService.Outcome outcome = chatService.run(str(body, "sessionId"), str(body, "userId"),
                    str(body, "message"), str(body, "mode"), null);
            if (outcome.error != null) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("error", outcome.error);
                error.put("traceId", outcome.trace.get("traceId"));
                error.put("sessionId", outcome.trace.get("sessionId"));
                return ResponseEntity.status(500).body(error);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("answer", outcome.answer());
            result.put("traceId", outcome.trace.get("traceId"));
            result.put("sessionId", outcome.trace.get("sessionId"));
            result.put("message", outcome.assistantMessage);
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return ResponseEntity.badRequest().body(error);
        }
    }
}
