package com.ingest.service.outreach;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PriorityProperties.class)
public class OutreachConfig {

	@Bean
	PriorityRanker priorityRanker(PriorityProperties properties, @Value("${app.as-of-date}") String asOfDate) {
		return new PriorityRanker(LocalDate.parse(asOfDate), properties.settings());
	}

	@Bean
	PriorityScore priorityScore(PriorityProperties properties, @Value("${app.as-of-date}") String asOfDate) {
		return new PriorityScore(LocalDate.parse(asOfDate), properties.settings());
	}

	@Bean
	DeadlineBoost deadlineBoost(@Value("${app.boost.enabled}") boolean enabled,
			@Value("${app.boost.multiplier}") BigDecimal multiplier,
			@Value("${app.boost.deadline-window-days}") int windowDays) {
		return new DeadlineBoost(enabled, multiplier, windowDays);
	}

	/** Gives the run date, in the plan's time zone. RUN_DATE_OVERRIDE pins it for testing. */
	@Bean
	Clock runClock(@Value("${app.run-date-override}") String override) {
		ZoneId zone = ZoneId.of("America/Chicago");
		return override.isBlank() ? Clock.system(zone)
				: Clock.fixed(LocalDate.parse(override).atTime(12, 0).atZone(zone).toInstant(), zone);
	}

}
