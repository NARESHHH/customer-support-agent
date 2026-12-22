package com.customersupport.agent.config;

import com.customersupport.agent.agent.GuardrailAdvisor;
import com.customersupport.agent.cache.SemanticCacheAdvisor;
import com.customersupport.agent.tools.CustomerSupportTools;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.io.ClassPathResource;

@Configuration
public class AiConfig {

	@Bean
	ChatClient supportChatClient(
			ChatClient.Builder builder,
			SessionService sessionService,
			VectorStore vectorStore,
			GuardrailAdvisor guardrailAdvisor,
			SemanticCacheAdvisor semanticCacheAdvisor,
			CustomerSupportTools supportTools,
			SupportProperties properties) {
		var advisors = new ArrayList<Advisor>();
		advisors.add(guardrailAdvisor);
		advisors.addAll(SessionAdvisors.builder(sessionService)
				.memory(memory -> memory.eventFilter(EventFilter.lastN(properties.memory().maxMessages())))
				.build());
		advisors.add(semanticCacheAdvisor);
		var ragAdvisor = QuestionAnswerAdvisor.builder(vectorStore)
				.searchRequest(SearchRequest.builder()
						.topK(properties.rag().topK())
						.similarityThreshold(properties.rag().similarityThreshold())
						.build())
				.order(1100)
				.build();
		advisors.add(ragAdvisor);
		var loggerAdvisor = SimpleLoggerAdvisor.builder()
				.requestToString(request -> "Support chat request")
				.responseToString(response -> "Support chat response")
				.order(Ordered.LOWEST_PRECEDENCE)
				.build();
		advisors.add(loggerAdvisor);

		return builder
				.defaultSystem(new ClassPathResource("prompts/system.st"))
				.defaultAdvisors(advisors.toArray(Advisor[]::new))
				.defaultTools(supportTools)
				.build();
	}

	@Bean(destroyMethod = "close")
	ExecutorService aiExecutor() {
		return Executors.newVirtualThreadPerTaskExecutor();
	}
}
