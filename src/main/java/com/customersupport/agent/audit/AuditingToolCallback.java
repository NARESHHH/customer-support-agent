package com.customersupport.agent.audit;

import com.customersupport.agent.tools.CustomerIdentity;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public class AuditingToolCallback implements ToolCallback {

	private static final Logger logger = LoggerFactory.getLogger(AuditingToolCallback.class);

	private final ToolCallback delegate;
	private final ToolAuditRepository auditRepository;
	private final ObjectMapper objectMapper;
	private final MeterRegistry meterRegistry;
	private final String toolName;

	public AuditingToolCallback(
			ToolCallback delegate,
			ToolAuditRepository auditRepository,
			ObjectMapper objectMapper,
			MeterRegistry meterRegistry) {
		this.delegate = delegate;
		this.auditRepository = auditRepository;
		this.objectMapper = objectMapper;
		this.meterRegistry = meterRegistry;
		this.toolName = delegate.getToolDefinition().name();
		meterRegistry.counter("support.tool.calls", "tool", toolName, "success", "true");
		meterRegistry.counter("support.tool.calls", "tool", toolName, "success", "false");
		meterRegistry.timer("support.tool.duration", "tool", toolName);
	}

	@Override
	public ToolDefinition getToolDefinition() {
		return delegate.getToolDefinition();
	}

	@Override
	public ToolMetadata getToolMetadata() {
		return delegate.getToolMetadata();
	}

	@Override
	public String call(String arguments) {
		return call(arguments, null);
	}

	@Override
	public String call(String arguments, ToolContext toolContext) {
		var identity = CustomerIdentity.from(toolContext).orElse(null);
		var startedAt = System.nanoTime();
		boolean success = false;
		String resultMessage = null;
		try {
			var result = delegate.call(arguments, toolContext);
			var outcome = outcome(result);
			success = outcome.success();
			resultMessage = outcome.message();
			return result;
		}
		catch (RuntimeException exception) {
			resultMessage = "Tool call failed.";
			throw exception;
		}
		finally {
			var durationMs = Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
			meterRegistry.counter(
					"support.tool.calls", "tool", toolName, "success", Boolean.toString(success)).increment();
			meterRegistry.timer("support.tool.duration", "tool", toolName)
					.record(durationMs, TimeUnit.MILLISECONDS);
			try {
				auditRepository.record(
						identity == null ? null : identity.username(),
						identity == null ? null : identity.accountId(),
						identity == null ? null : identity.conversationId(),
						toolName,
						arguments,
						success,
						resultMessage,
						durationMs);
			}
			catch (RuntimeException exception) {
				logger.warn("Could not write audit record for tool [{}].", toolName, exception);
			}
		}
	}

	private Outcome outcome(String result) {
		try {
			JsonNode node = objectMapper.readTree(result);
			JsonNode found = node == null ? null : node.get("found");
			JsonNode message = node == null ? null : node.get("message");
			boolean success = found == null || (found.isBoolean() && found.booleanValue());
			return new Outcome(success, message == null ? null : message.asString());
		}
		catch (Exception exception) {
			return new Outcome(true, null);
		}
	}

	private record Outcome(boolean success, String message) {
	}
}
