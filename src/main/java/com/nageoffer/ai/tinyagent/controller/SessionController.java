package com.nageoffer.ai.tinyagent.controller;

import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/sessions")
public class SessionController {

    private final RuntimeStore store;

    public SessionController(RuntimeStore store) {
        this.store = store;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) String userId) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sessions", store.listSessions(userId));
        return result;
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        String userId = body.get("userId") == null ? "u_1001" : body.get("userId").toString();
        String title = body.get("title") == null ? null : body.get("title").toString();
        String mode = body.get("mode") == null ? null : body.get("mode").toString();
        return store.createSession(userId, title, mode);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String id) {
        Map<String, Object> session = store.getSession(id);
        return session == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(session);
    }

    @PatchMapping("/{id}")
    public ResponseEntity<Map<String, Object>> rename(@PathVariable String id,
                                                       @RequestBody Map<String, Object> body) {
        Map<String, Object> session = store.getSession(id);
        if (session == null) {
            return ResponseEntity.notFound().build();
        }
        Object title = body.get("title");
        if (title != null) {
            store.updateSessionTitle(id, title.toString());
        }
        Object mode = body.get("mode");
        if (mode != null) {
            session.put("mode", mode.toString());
        }
        return ResponseEntity.ok(session);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable String id) {
        store.deleteSession(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        return result;
    }
}
