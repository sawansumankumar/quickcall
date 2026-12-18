package com.quickcall.controller;

import com.quickcall.config.QuickCallProperties;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class CreationRateLimiter {
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();
    private final QuickCallProperties properties;
    private final Clock clock;

    public CreationRateLimiter(QuickCallProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public boolean allow(String key) {
        Instant now = Instant.now(clock);
        Deque<Instant> bucket = attempts.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (bucket) {
            Instant cutoff = now.minus(properties.getRateLimit().getWindow());
            while (!bucket.isEmpty() && bucket.peekFirst().isBefore(cutoff)) bucket.removeFirst();
            if (bucket.size() >= properties.getRateLimit().getMaxCreates()) return false;
            bucket.addLast(now);
            return true;
        }
    }
}
