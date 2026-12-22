package com.customersupport.agent.security;

import com.customersupport.agent.config.SupportProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

@Configuration
public class ApiSecurityConfiguration {

	@Bean
	ApiKeyAuthenticationFilter apiKeyAuthenticationFilter(SupportProperties properties, ObjectMapper objectMapper) {
		return new ApiKeyAuthenticationFilter(properties, objectMapper);
	}

	@Bean
	RateLimitFilter rateLimitFilter(TokenBucketRateLimiter rateLimiter, ObjectMapper objectMapper) {
		return new RateLimitFilter(rateLimiter, objectMapper);
	}

	@Bean
	SecurityFilterChain apiSecurityFilterChain(
			HttpSecurity http,
			ApiKeyAuthenticationFilter apiKeyAuthenticationFilter,
			RateLimitFilter rateLimitFilter) throws Exception {
		return http
				.csrf(AbstractHttpConfigurer::disable)
				.cors(AbstractHttpConfigurer::disable)
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(authorize -> authorize
						.requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
						.requestMatchers("/api/**").authenticated()
						.anyRequest().permitAll())
				.addFilterBefore(apiKeyAuthenticationFilter,
						org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter.class)
				.addFilterAfter(rateLimitFilter, ApiKeyAuthenticationFilter.class)
				.httpBasic(AbstractHttpConfigurer::disable)
				.formLogin(AbstractHttpConfigurer::disable)
				.logout(AbstractHttpConfigurer::disable)
				.build();
	}
}
