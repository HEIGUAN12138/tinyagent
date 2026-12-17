package com.nageoffer.ai.tinyagent.controller;

import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/customers")
public class CustomerController {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final RuntimeStore store;

    public CustomerController(RuntimeStore store) {
        this.store = store;
    }

    @GetMapping
    public Map<String, Object> list() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("customers", store.listCustomers());
        return result;
    }

    @GetMapping("/{userId}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String userId) {
        Map<String, Object> customer = store.getCustomer(userId);
        return customer == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(customer);
    }

    @PutMapping("/{userId}/profile")
    public ResponseEntity<Map<String, Object>> updateProfile(@PathVariable String userId,
                                                              @RequestBody Map<String, Object> body) {
        Map<String, Object> customer = store.getCustomer(userId);
        if (customer == null) {
            return ResponseEntity.notFound().build();
        }
        if (body.containsKey("userProfile")) {
            customer.put("userProfile", body.get("userProfile"));
        }
        if (body.containsKey("interactionRecord")) {
            customer.put("interactionRecord", body.get("interactionRecord"));
        }
        customer.put("lastActiveAt", LocalDateTime.now().format(TS));
        return ResponseEntity.ok(customer);
    }

    @SuppressWarnings("unchecked")
    @PostMapping("/{userId}/memories")
    public ResponseEntity<Map<String, Object>> saveMemory(@PathVariable String userId,
                                                           @RequestBody Map<String, Object> body) {
        Map<String, Object> customer = store.getCustomer(userId);
        if (customer == null) {
            return ResponseEntity.notFound().build();
        }
        String key = body.get("key") == null || body.get("key").toString().isBlank()
                ? "profile:" + userId + ":" + System.currentTimeMillis()
                : body.get("key").toString();
        String content = body.get("content") == null ? "" : body.get("content").toString();
        String type = body.get("type") == null ? "userProfile" : body.get("type").toString();
        String createdAt = body.get("createdAt") == null
                ? LocalDateTime.now().format(TS) : body.get("createdAt").toString();

        List<Map<String, Object>> memories = (List<Map<String, Object>>) customer.get("memories");
        Map<String, Object> existing = null;
        for (Map<String, Object> memory : memories) {
            if (key.equals(memory.get("key"))) {
                existing = memory;
                break;
            }
        }
        if (existing == null) {
            existing = new LinkedHashMap<>();
            existing.put("key", key);
            existing.put("createdAt", createdAt);
            memories.add(0, existing);
        }
        existing.put("content", content);
        existing.put("type", type);
        customer.put("lastActiveAt", LocalDateTime.now().format(TS));
        return ResponseEntity.ok(customer);
    }

    @DeleteMapping("/{userId}/memories")
    public ResponseEntity<Map<String, Object>> deleteMemory(@PathVariable String userId,
                                                             @RequestParam String key) {
        Map<String, Object> customer = store.getCustomer(userId);
        if (customer == null) {
            return ResponseEntity.notFound().build();
        }
        Object memories = customer.get("memories");
        if (memories instanceof List<?> list) {
            ((List<Object>) list).removeIf(item -> item instanceof Map<?, ?> m && key.equals(m.get("key")));
        }
        return ResponseEntity.ok(customer);
    }
}
