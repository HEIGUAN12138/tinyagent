package com.nageoffer.ai.tinyagent.controller;

import com.nageoffer.ai.tinyagent.service.AssistService;
import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 客服辅助信息生成接口：独立调用入口，便于前端/调用方/接口学习。
 */
@RestController
@RequestMapping("/api/assist")
public class AssistController {

    private final AssistService assistService;
    private final RuntimeStore store;

    public AssistController(AssistService assistService, RuntimeStore store) {
        this.assistService = assistService;
        this.store = store;
    }

    @PostMapping("/analyze")
    public ResponseEntity<Map<String, Object>> analyze(@RequestBody Map<String, Object> body) {
        String userId = str(body, "userId");
        if (userId.isBlank()) {
            userId = "u_1001";
        }
        String message = str(body, "message").trim();
        if (message.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "message 不能为空"));
        }
        if (store.getCustomer(userId) == null) {
            return ResponseEntity.status(404).body(Map.of("error", "客户不存在：" + userId));
        }
        String sessionId = str(body, "sessionId");
        Map<String, Object> result = assistService.analyzeFromSession(userId, sessionId, message);
        Object persist = body.get("persist");
        if (persist != null && Boolean.parseBoolean(persist.toString())) {
            assistService.saveCandidates(userId, result);
            Map<String, Object> updated = store.getCustomer(userId);
            if (updated != null) {
                result.put("customerSnapshot", snapshotView(updated));
            }
        }
        return ResponseEntity.ok(result);
    }

    private Map<String, Object> snapshotView(Map<String, Object> customer) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("userId", customer.get("userId"));
        snap.put("nickname", customer.get("nickname"));
        snap.put("avatar", customer.get("avatar"));
        snap.put("userProfile", customer.get("userProfile"));
        snap.put("interactionRecord", customer.get("interactionRecord"));
        snap.put("lastActiveAt", customer.get("lastActiveAt"));
        Object memories = customer.get("memories");
        snap.put("memoryCount", memories instanceof java.util.List<?> l ? l.size() : 0);
        return snap;
    }

    private String str(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? "" : value.toString();
    }
}
