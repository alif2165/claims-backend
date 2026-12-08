package com.chubb.apac.claims.policy.service;

import com.chubb.apac.claims.policy.domain.PolicySnapshot;
import com.chubb.apac.claims.policy.repository.PolicyRepository;
import com.chubb.apac.claims.reference.configuration.ClaimsProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Cache-aside for a customer's policies, in Redis.
 *
 * <ol>
 *   <li>Look in Redis under {@code claims:<region>:policies:holder:<customerId>}.</li>
 *   <li>Hit: return the cached snapshots, no database call.</li>
 *   <li>Miss: read the customer's policies (with coverages) from Postgres, write them to Redis
 *       with a TTL, return them.</li>
 * </ol>
 *
 * One entry per customer serves both the claim report (filtered by line of business in memory)
 * and {@code GET /api/policies/mine}. Policies rarely change and there is no policy-change API yet,
 * so the TTL bounds staleness; {@link #evict} is the hook for when policies can change.
 *
 * The cache only speeds things up: if Redis is down or returns something unreadable, the
 * policies are read from Postgres and the request carries on.
 */
@Component
public class PolicyCache {

    private static final Logger log = LoggerFactory.getLogger(PolicyCache.class);
    private static final TypeReference<List<PolicySnapshot>> SNAPSHOTS = new TypeReference<>() {
    };

    private final StringRedisTemplate redis;
    private final PolicyRepository policies;
    private final ObjectMapper json;
    private final String region;
    private final Duration ttl;

    public PolicyCache(StringRedisTemplate redis, PolicyRepository policies, ObjectMapper json,
                       ClaimsProperties properties, @Value("${claims.policy-cache.ttl:30m}") Duration ttl) {
        this.redis = redis;
        this.policies = policies;
        this.json = json;
        this.region = properties.region();
        this.ttl = ttl;
    }

    /** The customer's policies in this region, ordered by policy number. */
    public List<PolicySnapshot> policiesOf(String holderId) {
        String key = key(holderId);
        String value;
        try {
            value = redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            // Redis down or slow: go straight to Postgres and don't try to write back (that would wait again).
            log.warn("POLICY CACHE unavailable ({}); reading from Postgres", e.toString());
            return load(holderId);
        }
        List<PolicySnapshot> cached = parse(key, value);
        if (cached != null) {
            log.info("POLICY CACHE HIT key={} policies={}", key, cached.size());
            return cached;
        }
        List<PolicySnapshot> loaded = load(holderId);
        log.info("POLICY CACHE MISS key={} loaded {} policies from Postgres", key, loaded.size());
        if (!loaded.isEmpty()) {
            // A customer with no policy isn't cached, so a policy bought a minute ago is found at once.
            write(key, loaded);
        }
        return loaded;
    }

    /** Drop a customer's entry, so the next read goes to Postgres (call when their policies change). */
    public void evict(String holderId) {
        try {
            redis.delete(key(holderId));
        } catch (RuntimeException e) {
            log.warn("POLICY CACHE evict failed for {} ({}); the entry expires with its TTL", holderId, e.toString());
        }
    }

    String key(String holderId) {
        return "claims:" + region + ":policies:holder:" + holderId;
    }

    private List<PolicySnapshot> load(String holderId) {
        return policies.findByHolderIdAndMarketOrderByPolicyNumber(holderId, region).stream()
                .map(PolicySnapshot::of)
                .toList();
    }

    private List<PolicySnapshot> parse(String key, String value) {
        if (value == null) {
            return null;
        }
        try {
            return json.readValue(value, SNAPSHOTS);
        } catch (Exception e) {
            log.warn("POLICY CACHE unreadable entry {} ({}); reading from Postgres", key, e.toString());
            return null;
        }
    }

    private void write(String key, List<PolicySnapshot> snapshots) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(snapshots), ttl);
        } catch (Exception e) {
            log.warn("POLICY CACHE write failed for {} ({}); next read goes to Postgres again", key, e.toString());
        }
    }
}
