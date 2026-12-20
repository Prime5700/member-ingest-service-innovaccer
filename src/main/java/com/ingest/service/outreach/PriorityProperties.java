package com.ingest.service.outreach;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * app.priority.* : ranking rules live in config, not code.
 *
 * @param order criteria in the order they are applied
 * @param higherTierIsHigherRisk true: tier 4 is the highest risk (an assumption, see SPEC)
 */
@ConfigurationProperties("app.priority")
public record PriorityProperties(List<PriorityRanker.Criterion> order, boolean higherTierIsHigherRisk) {

	public PriorityRanker.Settings settings() {
		return new PriorityRanker.Settings(order, higherTierIsHigherRisk);
	}

}
