package com.certgen.v2.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe, bounded, memory-safe rate limit registry.
 * Eliminates fast-path access-versus-eviction races using bin-level locks inside ConcurrentHashMap.
 * Enforces strict capacity limits via atomic CAS reservation.
 */
public class AtomicRateLimitRegistry {

    private final int capacity;
    private final Duration refillPeriod;
    private final int maxEntries;
    private final Duration idleExpiry;

    private final ConcurrentHashMap<String, BucketEntry> bucketCache;
    private final AtomicInteger globalEntryCount = new AtomicInteger(0);

    public AtomicRateLimitRegistry(int capacity, Duration refillPeriod, int maxEntries, Duration idleExpiry) {
        this.capacity = capacity;
        this.refillPeriod = refillPeriod;
        this.maxEntries = maxEntries;
        this.idleExpiry = idleExpiry;
        this.bucketCache = new ConcurrentHashMap<>(Math.min(maxEntries, 2048), 0.75f);
    }

    public static final class BucketEntry {
        private final Bucket bucket;
        private volatile long lastAccessEpochMs;

        public BucketEntry(Bucket bucket, long initialAccessEpochMs) {
            this.bucket = bucket;
            this.lastAccessEpochMs = initialAccessEpochMs;
        }

        public Bucket getBucket() { return bucket; }
        public long getLastAccessEpochMs() { return lastAccessEpochMs; }
        public void setLastAccessEpochMs(long lastAccessEpochMs) { this.lastAccessEpochMs = lastAccessEpochMs; }
    }

    public enum RateLimitResult {
        ALLOWED,
        RATE_LIMITED,
        CAPACITY_EXCEEDED
    }

    /**
     * Atomically resolves the bucket for clientIp, updates lastAccessEpochMs,
     * and consumes 1 token without any access-versus-eviction race.
     */
    public RateLimitResult tryConsume(String clientIp) {
        long now = System.currentTimeMillis();
        RateLimitResult[] resultHolder = new RateLimitResult[1];

        // 1. Bin-synchronized fast path: If already present, synchronize on the bin and consume inside computeIfPresent.
        // Neither eviction nor removal can interleave while computeIfPresent holds the node lock.
        BucketEntry existing = bucketCache.computeIfPresent(clientIp, (key, entry) -> {
            entry.setLastAccessEpochMs(now);
            boolean consumed = entry.getBucket().tryConsume(1);
            resultHolder[0] = consumed ? RateLimitResult.ALLOWED : RateLimitResult.RATE_LIMITED;
            return entry;
        });

        if (existing != null) {
            return resultHolder[0];
        }

        // 2. Capacity reservation: Key was absent or evicted. Reserve capacity slot before inserting.
        while (true) {
            int currentCount = globalEntryCount.get();
            if (currentCount >= maxEntries) {
                return RateLimitResult.CAPACITY_EXCEEDED;
            }
            if (globalEntryCount.compareAndSet(currentCount, currentCount + 1)) {
                break;
            }
        }

        // 3. Bin-synchronized creation path with leak prevention.
        boolean[] reservationUsed = new boolean[]{false};
        try {
            bucketCache.compute(clientIp, (key, current) -> {
                if (current != null) {
                    current.setLastAccessEpochMs(now);
                    boolean consumed = current.getBucket().tryConsume(1);
                    resultHolder[0] = consumed ? RateLimitResult.ALLOWED : RateLimitResult.RATE_LIMITED;
                    return current;
                }

                Bandwidth limit = Bandwidth.classic(capacity, Refill.greedy(capacity, refillPeriod));
                Bucket bucket = Bucket.builder().addLimit(limit).build();
                BucketEntry newEntry = new BucketEntry(bucket, now);

                boolean consumed = newEntry.getBucket().tryConsume(1);
                resultHolder[0] = consumed ? RateLimitResult.ALLOWED : RateLimitResult.RATE_LIMITED;

                reservationUsed[0] = true;
                return newEntry;
            });

            return resultHolder[0];
        } finally {
            if (!reservationUsed[0]) {
                globalEntryCount.decrementAndGet();
            }
        }
    }

    /**
     * Background eviction pass. Atomically checks and removes stale entries under bin locks.
     */
    public int evictStaleEntries() {
        long cutoff = System.currentTimeMillis() - idleExpiry.toMillis();
        AtomicInteger evictedCount = new AtomicInteger(0);

        for (String ip : bucketCache.keySet()) {
            boolean[] wasEvicted = new boolean[]{false};
            bucketCache.computeIfPresent(ip, (key, entry) -> {
                if (entry.getLastAccessEpochMs() <= cutoff) {
                    wasEvicted[0] = true;
                    return null; // Atomically removes from map under bin lock
                }
                return entry;
            });

            if (wasEvicted[0]) {
                globalEntryCount.decrementAndGet();
                evictedCount.incrementAndGet();
            }
        }
        return evictedCount.get();
    }

    public int getCapacity() { return capacity; }
    public int getMaxEntries() { return maxEntries; }
    public int getGlobalEntryCount() { return globalEntryCount.get(); }
    public int getCachedBucketCount() { return bucketCache.size(); }

    public void reset() {
        bucketCache.clear();
        globalEntryCount.set(0);
    }
}
