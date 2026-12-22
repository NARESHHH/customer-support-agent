package com.customersupport.agent.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.longThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.customersupport.agent.tools.CustomerIdentity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import tools.jackson.databind.json.JsonMapper;

class AuditingToolCallbackTest {

	private final ToolAuditRepository auditRepository = mock(ToolAuditRepository.class);
	private final CustomerIdentity identity = new CustomerIdentity("avery", "ACC-1001", "conversation-1");
	private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

	@Test
	void recordsSuccessfulToolResultsWithIdentityAndArguments() {
		var callback = callback(arguments -> "{\"found\":true,\"message\":\"Account found.\"}");

		var result = callback.call("{\"input\":\"value\"}", context());

		assertThat(result).contains("Account found");
		assertThat(meterRegistry.counter("support.tool.calls", "tool", "sampleTool", "success", "true").count())
				.isEqualTo(1);
		assertThat(meterRegistry.timer("support.tool.duration", "tool", "sampleTool").count()).isEqualTo(1);
		verify(auditRepository).record(
				eq("avery"),
				eq("ACC-1001"),
				eq("conversation-1"),
				eq("sampleTool"),
				eq("{\"input\":\"value\"}"),
				eq(true),
				eq("Account found."),
				longThat(duration -> duration >= 0));
	}

	@Test
	void recordsNotFoundToolResultsAsFailures() {
		var callback = callback(arguments -> "{\"found\":false,\"message\":\"No account found.\"}");

		callback.call("{}", context());

		assertThat(meterRegistry.counter("support.tool.calls", "tool", "sampleTool", "success", "false").count())
				.isEqualTo(1);
		verify(auditRepository).record(
				eq("avery"),
				eq("ACC-1001"),
				eq("conversation-1"),
				eq("sampleTool"),
				eq("{}"),
				eq(false),
				eq("No account found."),
				anyLong());
	}

	@Test
	void recordsExceptionsAsFailuresAndRethrowsThem() {
		var callback = callback(arguments -> {
			throw new IllegalStateException("tool failed");
		});

		assertThatThrownBy(() -> callback.call("{}", context()))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("tool failed");
		assertThat(meterRegistry.counter("support.tool.calls", "tool", "sampleTool", "success", "false").count())
				.isEqualTo(1);
		verify(auditRepository).record(
				eq("avery"),
				eq("ACC-1001"),
				eq("conversation-1"),
				eq("sampleTool"),
				eq("{}"),
				eq(false),
				eq("Tool call failed."),
				anyLong());
	}

	@Test
	void auditWriteFailureDoesNotFailTheToolCall() {
		var callback = callback(arguments -> "{\"found\":true,\"message\":\"Account found.\"}");
		doThrow(new IllegalStateException("audit unavailable"))
				.when(auditRepository)
				.record(eq("avery"), eq("ACC-1001"), eq("conversation-1"), eq("sampleTool"), eq("{}"),
						eq(true), eq("Account found."), anyLong());

		assertThat(callback.call("{}", context())).contains("Account found");
	}

	private AuditingToolCallback callback(java.util.function.Function<String, String> result) {
		ToolCallback delegate = new ToolCallback() {
			@Override
			public ToolDefinition getToolDefinition() {
				return ToolDefinition.builder()
						.name("sampleTool")
						.description("Sample callback.")
						.inputSchema("{}")
						.build();
			}

			@Override
			public String call(String arguments) {
				return result.apply(arguments);
			}
		};
		return new AuditingToolCallback(delegate, auditRepository, JsonMapper.builder().build(), meterRegistry);
	}

	private ToolContext context() {
		return new ToolContext(Map.of(CustomerIdentity.KEY, identity));
	}
}
