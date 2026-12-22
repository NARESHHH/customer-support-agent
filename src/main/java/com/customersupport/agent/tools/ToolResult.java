package com.customersupport.agent.tools;

public record ToolResult<T>(boolean found, String message, T data) {
}
