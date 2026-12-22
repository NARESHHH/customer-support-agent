package com.customersupport.agent.security;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class RateLimitFilterTest {

	private final RedisRateLimiter rateLimiter = mock(RedisRateLimiter.class);
	private final RateLimitFilter filter = new RateLimitFilter(rateLimiter, JsonMapper.builder().build());

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void keysAuthenticatedRequestsBySubject() throws Exception {
		var authentication = mock(Authentication.class);
		when(authentication.isAuthenticated()).thenReturn(true);
		when(authentication.getName()).thenReturn("avery");
		when(rateLimiter.tryAcquire("avery")).thenReturn(true);
		SecurityContextHolder.getContext().setAuthentication(authentication);
		var request = new MockHttpServletRequest();
		request.setRequestURI("/api/v1/chat");

		filter.doFilterInternal(request, new MockHttpServletResponse(), (req, res) -> {
		});

		verify(rateLimiter).tryAcquire("avery");
	}

	@Test
	void keysTokenRequestsByRemoteAddress() throws Exception {
		var authentication = mock(Authentication.class);
		when(authentication.isAuthenticated()).thenReturn(true);
		when(authentication.getName()).thenReturn("avery");
		SecurityContextHolder.getContext().setAuthentication(authentication);
		var request = new MockHttpServletRequest();
		request.setRequestURI("/api/v1/auth/token");
		request.setRemoteAddr("192.0.2.10");
		when(rateLimiter.tryAcquire("ip:192.0.2.10")).thenReturn(true);

		filter.doFilterInternal(request, new MockHttpServletResponse(), (req, res) -> {
		});

		verify(rateLimiter).tryAcquire("ip:192.0.2.10");
	}
}
