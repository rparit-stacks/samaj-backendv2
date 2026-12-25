package com.rps.samaj.config.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

import java.util.Collection;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Wraps another {@link CacheManager} (Redis) with a circuit breaker. After {@code failureThreshold} consecutive
 * failures the delegate is skipped for {@code openMillis}: reads behave as cache misses and writes/evictions are
 * no-ops, so a dead Redis costs nothing per request. After the window one request probes Redis again.
 * Cache names are unchanged.
 */
public class CircuitBreakerCacheManager implements CacheManager {

    private static final Logger log = LoggerFactory.getLogger(CircuitBreakerCacheManager.class);

    private final CacheManager delegate;
    private final int failureThreshold;
    private final long openMillis;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final AtomicLong openUntilMillis = new AtomicLong();
    private final ConcurrentMap<String, Cache> wrapped = new ConcurrentHashMap<>();

    public CircuitBreakerCacheManager(CacheManager delegate, int failureThreshold, long openMillis) {
        this.delegate = delegate;
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openMillis = Math.max(1000, openMillis);
    }

    @Override
    public Cache getCache(String name) {
        Cache existing = wrapped.get(name);
        if (existing != null) {
            return existing;
        }
        Cache inner = delegate.getCache(name);
        if (inner == null) {
            return null;
        }
        return wrapped.computeIfAbsent(name, n -> new GuardedCache(inner));
    }

    @Override
    public Collection<String> getCacheNames() {
        return delegate.getCacheNames();
    }

    private boolean isOpen() {
        return System.currentTimeMillis() < openUntilMillis.get();
    }

    private void onSuccess() {
        if (consecutiveFailures.get() != 0) {
            consecutiveFailures.set(0);
        }
    }

    private void onFailure(String op, String cacheName, RuntimeException e) {
        int n = consecutiveFailures.incrementAndGet();
        if (n >= failureThreshold) {
            boolean wasOpen = isOpen();
            openUntilMillis.set(System.currentTimeMillis() + openMillis);
            consecutiveFailures.set(0);
            if (!wasOpen) {
                log.warn("Cache layer unavailable ({} on {}: {}); skipping Redis for {} s", op, cacheName,
                        e.toString(), openMillis / 1000);
            }
        }
    }

    private final class GuardedCache implements Cache {

        private final Cache inner;

        GuardedCache(Cache inner) {
            this.inner = inner;
        }

        @Override
        public String getName() {
            return inner.getName();
        }

        @Override
        public Object getNativeCache() {
            return inner.getNativeCache();
        }

        @Override
        public ValueWrapper get(Object key) {
            if (isOpen()) {
                return null;
            }
            try {
                ValueWrapper v = inner.get(key);
                onSuccess();
                return v;
            } catch (RuntimeException e) {
                onFailure("get", getName(), e);
                return null;
            }
        }

        @Override
        public <T> T get(Object key, Class<T> type) {
            if (isOpen()) {
                return null;
            }
            try {
                T v = inner.get(key, type);
                onSuccess();
                return v;
            } catch (RuntimeException e) {
                onFailure("get", getName(), e);
                return null;
            }
        }

        @Override
        public <T> T get(Object key, Callable<T> valueLoader) {
            if (!isOpen()) {
                try {
                    T v = inner.get(key, valueLoader);
                    onSuccess();
                    return v;
                } catch (ValueRetrievalException e) {
                    throw e;
                } catch (RuntimeException e) {
                    onFailure("get", getName(), e);
                }
            }
            try {
                return valueLoader.call();
            } catch (Exception e) {
                throw new ValueRetrievalException(key, valueLoader, e);
            }
        }

        @Override
        public void put(Object key, Object value) {
            if (isOpen()) {
                return;
            }
            try {
                inner.put(key, value);
                onSuccess();
            } catch (RuntimeException e) {
                onFailure("put", getName(), e);
            }
        }

        @Override
        public ValueWrapper putIfAbsent(Object key, Object value) {
            if (isOpen()) {
                return null;
            }
            try {
                ValueWrapper v = inner.putIfAbsent(key, value);
                onSuccess();
                return v;
            } catch (RuntimeException e) {
                onFailure("putIfAbsent", getName(), e);
                return null;
            }
        }

        @Override
        public void evict(Object key) {
            if (isOpen()) {
                return;
            }
            try {
                inner.evict(key);
                onSuccess();
            } catch (RuntimeException e) {
                onFailure("evict", getName(), e);
            }
        }

        @Override
        public boolean evictIfPresent(Object key) {
            if (isOpen()) {
                return false;
            }
            try {
                boolean r = inner.evictIfPresent(key);
                onSuccess();
                return r;
            } catch (RuntimeException e) {
                onFailure("evict", getName(), e);
                return false;
            }
        }

        @Override
        public void clear() {
            if (isOpen()) {
                return;
            }
            try {
                inner.clear();
                onSuccess();
            } catch (RuntimeException e) {
                onFailure("clear", getName(), e);
            }
        }

        @Override
        public boolean invalidate() {
            if (isOpen()) {
                return false;
            }
            try {
                boolean r = inner.invalidate();
                onSuccess();
                return r;
            } catch (RuntimeException e) {
                onFailure("clear", getName(), e);
                return false;
            }
        }
    }
}
