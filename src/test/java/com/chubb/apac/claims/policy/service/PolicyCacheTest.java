package com.chubb.apac.claims.policy.service;

import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.policy.domain.Peril;
import com.chubb.apac.claims.policy.domain.Policy;
import com.chubb.apac.claims.policy.domain.PolicySnapshot;
import com.chubb.apac.claims.policy.domain.PolicyStatus;
import com.chubb.apac.claims.policy.repository.PolicyRepository;
import com.chubb.apac.claims.reference.configuration.ClaimsProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Cache-aside: Redis first, Postgres on a miss (then cached), Postgres again if Redis fails. */
class PolicyCacheTest {

    private static final String KEY = "claims:SG:policies:holder:cust-1";

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final PolicyRepository repository = mock(PolicyRepository.class);
    private final ObjectMapper json = JsonMapper.builder().findAndAddModules().build();
    private final ClaimsProperties properties = new ClaimsProperties("SG",
            Map.of("SG", new ClaimsProperties.Region("SGD", "Asia/Singapore")), "claims.claim-events");
    private final PolicyCache cache = new PolicyCache(redis, repository, json, properties, Duration.ofMinutes(30));

    private final Policy policy = new Policy("SG-MOTOR-0002", "cust-1", "SG", LineOfBusiness.MOTOR,
            PolicyStatus.ACTIVE, LocalDate.parse("2026-06-01"), LocalDate.parse("2027-05-31"), "SGD")
            .cover(Peril.THEFT, new BigDecimal("80000.00"), new BigDecimal("1000.00"));

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void missReadsPostgresAndCachesTheResultWithTheTtl() throws Exception {
        when(repository.findByHolderIdAndMarketOrderByPolicyNumber("cust-1", "SG")).thenReturn(List.of(policy));

        List<PolicySnapshot> result = cache.policiesOf("cust-1");

        assertThat(result).containsExactly(PolicySnapshot.of(policy));
        verify(values).set(KEY, json.writeValueAsString(result), Duration.ofMinutes(30));
    }

    @Test
    void hitIsServedFromRedisWithoutTouchingPostgres() throws Exception {
        PolicySnapshot snapshot = PolicySnapshot.of(policy);
        when(values.get(KEY)).thenReturn(json.writeValueAsString(List.of(snapshot)));

        List<PolicySnapshot> result = cache.policiesOf("cust-1");

        assertThat(result).containsExactly(snapshot);
        assertThat(result.get(0).checkCoverage(Peril.THEFT, LocalDate.parse("2026-11-30")).excess())
                .isEqualByComparingTo("1000");
        verifyNoInteractions(repository);
    }

    @Test
    void redisDownFallsBackToPostgres() {
        when(values.get(KEY)).thenThrow(new RedisConnectionFailureException("connection refused"));
        when(repository.findByHolderIdAndMarketOrderByPolicyNumber("cust-1", "SG")).thenReturn(List.of(policy));

        assertThat(cache.policiesOf("cust-1")).containsExactly(PolicySnapshot.of(policy));
        // no write-back while Redis is down, so the request doesn't wait for a second timeout
        verify(values, never()).set(anyString(), anyString(), eq(Duration.ofMinutes(30)));
    }

    @Test
    void failedWriteStillReturnsThePolicies() {
        doThrow(new RedisConnectionFailureException("connection reset"))
                .when(values).set(anyString(), anyString(), eq(Duration.ofMinutes(30)));
        when(repository.findByHolderIdAndMarketOrderByPolicyNumber("cust-1", "SG")).thenReturn(List.of(policy));

        assertThat(cache.policiesOf("cust-1")).containsExactly(PolicySnapshot.of(policy));
    }

    @Test
    void unreadableEntryIsTreatedAsAMiss() {
        when(values.get(KEY)).thenReturn("{not json");
        when(repository.findByHolderIdAndMarketOrderByPolicyNumber("cust-1", "SG")).thenReturn(List.of(policy));

        assertThat(cache.policiesOf("cust-1")).containsExactly(PolicySnapshot.of(policy));
    }

    @Test
    void customerWithoutPoliciesIsNotCached() {
        when(repository.findByHolderIdAndMarketOrderByPolicyNumber("cust-2", "SG")).thenReturn(List.of());

        assertThat(cache.policiesOf("cust-2")).isEmpty();
        verify(values, never()).set(anyString(), anyString(), eq(Duration.ofMinutes(30)));
    }

    @Test
    void evictDeletesTheCustomersEntry() {
        cache.evict("cust-1");
        verify(redis).delete(KEY);
    }
}
