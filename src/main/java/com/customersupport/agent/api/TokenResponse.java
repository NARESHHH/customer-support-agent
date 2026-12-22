package com.customersupport.agent.api;

public record TokenResponse(String accessToken, String tokenType, long expiresIn) {
}
