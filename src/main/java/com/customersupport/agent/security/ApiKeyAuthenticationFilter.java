package com.customersupport.agent.security;

import com.customersupport.agent.config.SupportProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

	private static final String API_KEY_HEADER = "X-API-Key";

	private final SupportProperties properties;
	private final ObjectMapper objectMapper;

	public ApiKeyAuthenticationFilter(SupportProperties properties, ObjectMapper objectMapper) {
		this.properties = properties;
		this.objectMapper = objectMapper;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith("/api/");
	}

	@Override
	protected boolean shouldNotFilterAsyncDispatch() {
		return false;
	}

	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		var apiKey = request.getHeader(API_KEY_HEADER);
		if (apiKey == null || apiKey.isBlank()) {
			writeProblem(response, HttpStatus.UNAUTHORIZED, "API key required", "Supply an X-API-Key header.");
			return;
		}
		if (!matchesConfiguredKey(apiKey)) {
			writeProblem(response, HttpStatus.FORBIDDEN, "Invalid API key", "The supplied API key is not accepted.");
			return;
		}

		var authentication = new UsernamePasswordAuthenticationToken(
				"api-client", null, List.of(new SimpleGrantedAuthority("ROLE_API_CLIENT")));
		SecurityContextHolder.getContext().setAuthentication(authentication);
		filterChain.doFilter(request, response);
	}

	private boolean matchesConfiguredKey(String candidate) {
		var candidateBytes = candidate.getBytes(StandardCharsets.UTF_8);
		return properties.security().apiKeys().stream()
				.filter(key -> key != null && !key.isBlank())
				.anyMatch(key -> MessageDigest.isEqual(candidateBytes, key.getBytes(StandardCharsets.UTF_8)));
	}

	private void writeProblem(HttpServletResponse response, HttpStatus status, String title, String detail)
			throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		var problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setTitle(title);
		objectMapper.writeValue(response.getOutputStream(), problem);
	}
}
