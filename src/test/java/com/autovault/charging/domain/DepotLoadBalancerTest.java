package com.autovault.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.autovault.charging.domain.DepotLoadBalancer.SessionDemand;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DepotLoadBalancerTest {

    @Test
    void grantsFullCeilingPowerWhenAggregateDemandFitsWithinTransformerCapacity() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();

        Map<UUID, BigDecimal> result = DepotLoadBalancer.allocateLoad(
            new BigDecimal("300.00"),
            List.of(
                new SessionDemand(s1, new BigDecimal("150.00")),
                new SessionDemand(s2, new BigDecimal("100.00"))));

        assertThat(result.get(s1)).isEqualByComparingTo("150.00");
        assertThat(result.get(s2)).isEqualByComparingTo("100.00");
    }

    @Test
    void curtailsProportionallyAndNeverExceedsTransformerCapacityEvenOnRepeatingDecimals() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID s3 = UUID.randomUUID();

        BigDecimal transformerKw = new BigDecimal("200.00");
        Map<UUID, BigDecimal> allocations = DepotLoadBalancer.allocateLoad(
            transformerKw,
            List.of(
                new SessionDemand(s1, new BigDecimal("150.00")),
                new SessionDemand(s2, new BigDecimal("150.00")),
                new SessionDemand(s3, new BigDecimal("150.00"))));

        assertThat(allocations.get(s1)).isEqualByComparingTo("66.66");
        assertThat(allocations.get(s2)).isEqualByComparingTo("66.66");
        assertThat(allocations.get(s3)).isEqualByComparingTo("66.66");

        BigDecimal totalDraw = allocations.values().stream()
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(totalDraw).isLessThanOrEqualTo(transformerKw);
    }

    @Test
    void allocatesWeightedSharesAcrossAsymmetricStallsUnderLoadConstraint() {
        UUID fastDc = UUID.randomUUID();
        UUID acLevel2 = UUID.randomUUID();

        Map<UUID, BigDecimal> allocations = DepotLoadBalancer.allocateLoad(
            new BigDecimal("100.00"),
            List.of(
                new SessionDemand(fastDc, new BigDecimal("150.00")),
                new SessionDemand(acLevel2, new BigDecimal("50.00"))));

        assertThat(allocations.get(fastDc)).isEqualByComparingTo("75.00");
        assertThat(allocations.get(acLevel2)).isEqualByComparingTo("25.00");
    }
}
