package com.customersupport.agent.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TokenRequest(
		@NotBlank @Size(max = 64) String username,
		@NotBlank @Size(max = 72) String password) {
}
