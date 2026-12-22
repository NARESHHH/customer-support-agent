package com.customersupport.agent.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class RateLimitFilter extends OncePerRequestFilter {

	private final TokenBucketRateLimiter rateLimiter;
	private final ObjectMapper objectMapper;

	public RateLimitFilter(TokenBucketRateLimiter rateLimiter, ObjectMapper objectMapper) {
		this.rateLimiter = rateLimiter;
		this.objectMapper = objectMapper;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith("/api/");
	}

	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		if (SecurityContextHolder.getContext().getAuthentication() == null
				|| !rateLimiter.tryAcquire(request.getHeader("X-API-Key"))) {
			response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
			response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
			var problem = ProblemDetail.forStatusAndDetail(
					HttpStatus.TOO_MANY_REQUESTS, "The request limit for this API key has been reached.");
			problem.setTitle("Rate limit exceeded");
			objectMapper.writeValue(response.getOutputStream(), problem);
			return;
		}
		filterChain.doFilter(request, response);
	}
}
