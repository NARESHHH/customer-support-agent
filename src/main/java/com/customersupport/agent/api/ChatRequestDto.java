package com.customersupport.agent.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatRequestDto(
		@Size(max = 36) String conversationId,
		@NotBlank @Size(max = 10000) String message) {
}
