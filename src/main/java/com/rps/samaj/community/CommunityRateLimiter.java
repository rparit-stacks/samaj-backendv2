package com.rps.samaj.community;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.ConcurrentHashMap;

/** Minimal fixed-window per-user limiter for heavy write endpoints (in-process, bounded). */
@Component
public class CommunityRateLimiter {

    private static final int MAX_KEYS = 20_000;

    private record Window(long startMillis, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public void check(String key, int maxPerWindow, long windowMillis) {
        long now = System.currentTimeMillis();
        if (windows.size() > MAX_KEYS) {
            windows.entrySet().removeIf(e -> now - e.getValue().startMillis() > 120_000L);
            if (windows.size() > MAX_KEYS) {
                windows.clear();
            }
        }
        Window w = windows.compute(key, (k, cur) -> {
            if (cur == null || now - cur.startMillis() >= windowMillis) {
                return new Window(now, 1);
            }
            return new Window(cur.startMillis(), cur.count() + 1);
        });
        if (w.count() > maxPerWindow) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "You are doing that too fast. Please wait a moment.");
        }
    }
}
