package com.customersupport.agent.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

public class RateLimitFilter extends OncePerRequestFilter {

	private static final String TOKEN_PATH = "/api/v1/auth/token";

	private final RedisRateLimiter rateLimiter;
	private final ObjectMapper objectMapper;

	public RateLimitFilter(RedisRateLimiter rateLimiter, ObjectMapper objectMapper) {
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
		if (!rateLimiter.tryAcquire(clientKey(request))) {
			response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
			response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
			var problem = ProblemDetail.forStatusAndDetail(
					HttpStatus.TOO_MANY_REQUESTS, "The request limit for this client has been reached.");
			problem.setTitle("Rate limit exceeded");
			objectMapper.writeValue(response.getOutputStream(), problem);
			return;
		}
		filterChain.doFilter(request, response);
	}

	private String clientKey(HttpServletRequest request) {
		if (TOKEN_PATH.equals(request.getRequestURI())) {
			return "ip:" + request.getRemoteAddr();
		}
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.isAuthenticated()
				&& !(authentication instanceof AnonymousAuthenticationToken)) {
			return authentication.getName();
		}
		return "ip:" + request.getRemoteAddr();
	}
}
