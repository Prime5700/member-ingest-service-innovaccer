package com.ingest.service.outreach;

import java.time.LocalDate;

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

}
