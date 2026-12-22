package com.customersupport.agent.security;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.ObjectMapper;

@Configuration
public class ApiSecurityConfiguration {

	@Bean
	RateLimitFilter rateLimitFilter(RedisRateLimiter rateLimiter, ObjectMapper objectMapper) {
		return new RateLimitFilter(rateLimiter, objectMapper);
	}

	@Bean
	FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
		var registration = new FilterRegistrationBean<>(filter);
		registration.setEnabled(false);
		return registration;
	}

	@Bean
	JwtAuthenticationConverter jwtAuthenticationConverter() {
		var converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(jwt -> {
			var roles = jwt.getClaimAsStringList("roles");
			return roles == null ? List.of()
					: roles.stream().map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role)).toList();
		});
		return converter;
	}

	@Bean
	SecurityFilterChain apiSecurityFilterChain(
			HttpSecurity http,
			RateLimitFilter rateLimitFilter,
			JwtAuthenticationConverter jwtAuthenticationConverter,
			ObjectMapper objectMapper) throws Exception {
		AuthenticationEntryPoint authenticationEntryPoint = (request, response, exception) ->
				writeProblem(response, objectMapper, request.getRequestURI(), HttpStatus.UNAUTHORIZED,
						"Unauthorized", "Authentication is required to access this resource.");
		AccessDeniedHandler accessDeniedHandler = (request, response, exception) ->
				writeProblem(response, objectMapper, request.getRequestURI(), HttpStatus.FORBIDDEN,
						"Forbidden", "You are not permitted to access this resource.");

		return http
				.csrf(AbstractHttpConfigurer::disable)
				.cors(AbstractHttpConfigurer::disable)
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(authorize -> authorize
						.requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info",
								"/actuator/prometheus").permitAll()
						.requestMatchers("/api/v1/auth/token").permitAll()
						.requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
						.requestMatchers("/api/**").hasRole("CUSTOMER")
						.requestMatchers("/actuator/**").hasRole("ADMIN")
						.anyRequest().denyAll())
				.exceptionHandling(exceptions -> exceptions
						.authenticationEntryPoint(authenticationEntryPoint)
						.accessDeniedHandler(accessDeniedHandler))
				.oauth2ResourceServer(resourceServer -> resourceServer
						.authenticationEntryPoint(authenticationEntryPoint)
						.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)))
				.addFilterAfter(rateLimitFilter, BearerTokenAuthenticationFilter.class)
				.httpBasic(AbstractHttpConfigurer::disable)
				.formLogin(AbstractHttpConfigurer::disable)
				.logout(AbstractHttpConfigurer::disable)
				.build();
	}

	private void writeProblem(
			HttpServletResponse response,
			ObjectMapper objectMapper,
			String requestUri,
			HttpStatus status,
			String title,
			String detail) throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		var problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setTitle(title);
		problem.setInstance(URI.create(requestUri));
		objectMapper.writeValue(response.getOutputStream(), problem);
	}
}
