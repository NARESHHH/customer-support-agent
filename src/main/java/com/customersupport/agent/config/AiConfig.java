package com.customersupport.agent.config;

import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

	@Bean(destroyMethod = "close")
	ExecutorService aiExecutor() {
		return Executors.newVirtualThreadPerTaskExecutor();
	}

	@Bean
	Clock systemClock() {
		return Clock.systemUTC();
	}
}
