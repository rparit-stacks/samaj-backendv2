package com.rps.samaj.config.cache;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Tiny in-process cache with a per-entry TTL and a hard size bound. No external dependency, never blocks and
 * never fails: a first-level cache for hot read endpoints that must not depend on Redis.
 */
public final class LocalTtlCache<K, V> {

    private record Entry<V>(V value, long expiresAtNanos) {
    }

    private final ConcurrentHashMap<K, Entry<V>> map = new ConcurrentHashMap<>();
    private final long ttlNanos;
    private final int maxEntries;

    public LocalTtlCache(long ttlMillis, int maxEntries) {
        this.ttlNanos = ttlMillis * 1_000_000L;
        this.maxEntries = Math.max(16, maxEntries);
    }

    public V get(K key) {
        Entry<V> e = map.get(key);
        if (e == null) {
            return null;
        }
        if (System.nanoTime() - e.expiresAtNanos() >= 0) {
            map.remove(key, e);
            return null;
        }
        return e.value();
    }

    public void put(K key, V value) {
        if (key == null || value == null) {
            return;
        }
        if (map.size() >= maxEntries) {
            long now = System.nanoTime();
            map.entrySet().removeIf(en -> now - en.getValue().expiresAtNanos() >= 0);
            if (map.size() >= maxEntries) {
                map.clear();
            }
        }
        map.put(key, new Entry<>(value, System.nanoTime() + ttlNanos));
    }

    public void clear() {
        map.clear();
    }
}
