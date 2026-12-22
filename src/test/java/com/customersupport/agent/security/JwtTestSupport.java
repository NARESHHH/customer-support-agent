package com.customersupport.agent.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

public final class JwtTestSupport {

	private static final JsonMapper jsonMapper = JsonMapper.builder().build();

	private JwtTestSupport() {
	}

	public static String token(MockMvc mockMvc, String username, String password) throws Exception {
		var response = mockMvc.perform(post("/api/v1/auth/token")
						.contentType(MediaType.APPLICATION_JSON)
						.content(jsonMapper.writeValueAsString(new Credentials(username, password))))
				.andExpect(status().isOk())
				.andReturn()
				.getResponse()
				.getContentAsString();
		return jsonMapper.readTree(response).get("accessToken").asString();
	}

	private record Credentials(String username, String password) {
	}
}
