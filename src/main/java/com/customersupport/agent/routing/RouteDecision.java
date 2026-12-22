package com.customersupport.agent.routing;

public record RouteDecision(Specialist specialist, double confidence, String reason) {
}
