package com.customersupport.agent.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.customersupport.agent.SupportTestProperties;
import com.customersupport.agent.agent.GuardrailAdvisor;
import com.customersupport.agent.agent.ResilientModelAdvisor;
import com.customersupport.agent.audit.ToolAuditRepository;
import com.customersupport.agent.cache.SemanticCacheRepository;
import com.customersupport.agent.escalation.EscalationService;
import com.customersupport.agent.tools.CustomerSupportTools;
import com.customersupport.agent.tickets.TicketWorkflowService;
import com.customersupport.agent.support.AccountRepository;
import com.customersupport.agent.support.BillingRepository;
import com.customersupport.agent.support.OutageRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

class SpecialistRegistryTest {

	private static final String BASE_PROMPT = read("prompts/system.st");

	@Test
	void exposesOnlyTheConfiguredToolsAndCombinesEachSpecialistPromptWithTheSharedPrompt() {
		var properties = SupportTestProperties.create("");
		var tools = new CustomerSupportTools(
				mock(AccountRepository.class),
				mock(BillingRepository.class),
				mock(OutageRepository.class),
				mock(TicketWorkflowService.class),
				mock(EscalationService.class));
		var registry = new SpecialistRegistry(
				ChatClient.builder(mock(ChatModel.class)),
				mock(SessionService.class),
				mock(VectorStore.class),
				mock(GuardrailAdvisor.class),
				mock(ResilientModelAdvisor.class),
				tools,
				properties,
				mock(ToolAuditRepository.class),
				JsonMapper.builder().build(),
				mock(EmbeddingModel.class),
				mock(SemanticCacheRepository.class),
				new SimpleMeterRegistry());

		assertThat(registry.toolNames(Specialist.BILLING))
				.isEqualTo(Set.of("getAccount", "getBillingSummary", "draftSupportTicket", "requestHumanAgent"));
		assertThat(registry.toolNames(Specialist.OUTAGE))
				.isEqualTo(Set.of("checkOutage", "getAccount", "draftSupportTicket", "requestHumanAgent"));
		assertThat(registry.toolNames(Specialist.TECHNICAL))
				.isEqualTo(Set.of("checkOutage", "draftSupportTicket", "requestHumanAgent"));
		assertThat(registry.toolNames(Specialist.GENERAL))
				.isEqualTo(Set.of("getAccount", "draftSupportTicket", "requestHumanAgent"));

		for (Specialist specialist : Set.of(
				Specialist.BILLING, Specialist.OUTAGE, Specialist.TECHNICAL, Specialist.GENERAL)) {
			String prompt = registry.systemPrompt(specialist);
			assertThat(prompt).startsWith(BASE_PROMPT + "\n\n");
			assertThat(prompt).contains(read(
					"prompts/specialists/" + specialist.name().toLowerCase(Locale.ROOT) + ".st"));
			assertThat(registry.client(specialist)).isNotNull();
		}
		assertThatThrownBy(() -> registry.client(Specialist.HUMAN)).isInstanceOf(IllegalArgumentException.class);
	}

	private static String read(String path) {
		try {
			return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
		}
		catch (java.io.IOException exception) {
			throw new IllegalStateException(exception);
		}
	}
}
