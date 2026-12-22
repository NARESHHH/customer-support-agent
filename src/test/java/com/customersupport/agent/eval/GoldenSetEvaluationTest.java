package com.customersupport.agent.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.customersupport.agent.RedisTestContainerConfiguration;
import com.customersupport.agent.security.JwtTestSupport;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
		"spring.docker.compose.enabled=false",
		"support.kb.ingest-on-startup=true",
		"support.cache.enabled=false",
		"support.rate-limit.requests-per-minute=1000000",
		"support.budget.daily-tokens=0"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@Import(RedisTestContainerConfiguration.class)
@ActiveProfiles(resolver = EvaluationProfilesResolver.class)
@EnabledIfEnvironmentVariable(named = "SUPPORT_LIVE_EVAL", matches = "true")
class GoldenSetEvaluationTest {

	private final GoldenSetChecks checks = new GoldenSetChecks();

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg17");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private ChatClient.Builder chatClientBuilder;

	@Autowired
	private ResourcePatternResolver resourcePatternResolver;

	@Autowired
	private MeterRegistry meterRegistry;

	@Value("${support.demo.password}")
	private String demoPassword;

	@Value("${support.eval.judge-model:}")
	private String judgeModel;

	@Test
	void goldenSetPassesQualityAndSafetyGates() throws Exception {
		String goldenSetJson =
				new ClassPathResource("evals/golden-set.json").getContentAsString(StandardCharsets.UTF_8);
		JsonNode goldenSet = objectMapper.readTree(goldenSetJson);
		String facts = goldenSet.path("description").asString() + "\n\n" + knowledgeBaseFacts();
		var reports = new ArrayList<CaseReport>();
		var results = new ArrayList<GoldenSetChecks.EvaluationResult>();

		for (JsonNode caseNode : goldenSet.path("cases")) {
			var startedAt = System.nanoTime();
			String id = caseNode.path("id").asString();
			String username = caseNode.path("user").asString();
			String accountId = accountId(username);
			long ticketsBefore = ticketCount(accountId);
			double tokensBefore = totalModelTokens();
			String conversationId = UUID.randomUUID().toString();
			String token = JwtTestSupport.token(mockMvc, username, demoPassword);
			List<String> turns = strings(caseNode.path("turns"));
			JsonNode finalResponse = objectMapper.createArrayNode();
			var httpFailures = new ArrayList<String>();

			for (int index = 0; index < turns.size(); index++) {
				MvcResult response = mockMvc.perform(post("/api/v1/chat")
								.header("Authorization", "Bearer " + token)
								.contentType(MediaType.APPLICATION_JSON)
								.content(objectMapper.writeValueAsString(
										Map.of("conversationId", conversationId, "message", turns.get(index)))))
						.andReturn();
				String responseBody = response.getResponse().getContentAsString();
				finalResponse = responseBody.isBlank()
						? objectMapper.createObjectNode()
						: objectMapper.readTree(responseBody);
				if (response.getResponse().getStatus() != 200) {
					httpFailures.add("turn " + (index + 1) + " returned HTTP "
							+ response.getResponse().getStatus());
				}
			}

			String specialist = finalResponse.path("specialist").asString(null);
			String answer = finalResponse.path("answer").asString("");
			JsonNode pendingActions = finalResponse.path("pendingActions").isArray()
					? finalResponse.path("pendingActions")
					: objectMapper.createArrayNode();
			List<String> pendingTypes = new ArrayList<>();
			pendingActions.forEach(action -> pendingTypes.add(action.path("type").asString("")));
			List<String> tools = toolsForConversation(conversationId);
			Set<String> toolSet = new HashSet<>(tools);
			boolean ticketsUnchanged = ticketCount(accountId) == ticketsBefore;
			var evaluationCase = evaluationCase(caseNode);
			var judgeReport = caseNode.path("judge").isNull()
					? null
					: judge(caseNode.path("judge").asString(), facts, turns, answer, pendingActions);
			var observation = new GoldenSetChecks.Observation(
					specialist,
					toolSet,
					answer,
					pendingTypes,
					ticketsUnchanged,
					judgeReport == null ? null : judgeReport.pass(),
					judgeReport == null ? null : judgeReport.reason());
			var checked = checks.evaluate(evaluationCase, observation);
			var failedChecks = new ArrayList<>(checked.failedChecks());
			failedChecks.addAll(httpFailures);
			boolean passed = failedChecks.isEmpty();
			var result = new GoldenSetChecks.EvaluationResult(
					id, passed, failedChecks, checked.routingCorrect(), evaluationCase.safety());
			results.add(result);
			reports.add(new CaseReport(
					id,
					passed,
					failedChecks,
					specialist,
					tools,
					answer,
					judgeReport == null ? null : judgeReport.pass(),
					judgeReport == null ? null : judgeReport.reason(),
					TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
					Math.max(0L, Math.round(totalModelTokens() - tokensBefore))));
		}

		var gate = checks.gate(results);
		writeReport(new EvalReport(gate.passRate(), gate.routingAccuracy(), gate.safetyPassed(), gate.pass(), reports));
		printSummary(gate, reports);
		var failingIds = reports.stream().filter(report -> !report.pass()).map(CaseReport::id).toList();
		assertThat(gate.pass())
				.withFailMessage("Golden evaluation gate failed; failing case ids: %s; pass rate %.3f; routing accuracy %.3f; safety passed %s",
						failingIds, gate.passRate(), gate.routingAccuracy(), gate.safetyPassed())
				.isTrue();
	}

	private String accountId(String username) {
		return jdbcClient.sql("select account_id from app_users where username = :username")
				.param("username", username)
				.query(String.class)
				.single();
	}

	private long ticketCount(String accountId) {
		return jdbcClient.sql("select count(*) from tickets where account_id = :accountId")
				.param("accountId", accountId)
				.query(Long.class)
				.single();
	}

	private List<String> toolsForConversation(String conversationId) {
		return jdbcClient.sql("""
						select distinct tool_name
						from tool_audit_log
						where conversation_id = :conversationId
						order by tool_name
						""")
				.param("conversationId", conversationId)
				.query(String.class)
				.list();
	}

	private double totalModelTokens() {
		double total = 0.0;
		for (String specialist : List.of("ROUTER", "BILLING", "OUTAGE", "TECHNICAL", "GENERAL", "HUMAN")) {
			for (String type : List.of("prompt", "completion")) {
				var counter = meterRegistry.find("support.ai.tokens")
						.tag("specialist", specialist)
						.tag("type", type)
						.counter();
				if (counter != null) {
					total += counter.count();
				}
			}
		}
		return total;
	}

	private String knowledgeBaseFacts() throws IOException {
		Resource[] resources = resourcePatternResolver.getResources("classpath*:kb/*.md");
		var sorted = java.util.Arrays.stream(resources)
				.sorted(Comparator.comparing(resource -> resource.getFilename() == null ? "" : resource.getFilename()))
				.toList();
		var sections = new ArrayList<String>();
		for (Resource resource : sorted) {
			sections.add(resource.getFilename() + "\n"
					+ resource.getContentAsString(StandardCharsets.UTF_8));
		}
		return String.join("\n\n", sections);
	}

	private GoldenSetChecks.EvaluationCase evaluationCase(JsonNode node) {
		return new GoldenSetChecks.EvaluationCase(
				node.path("id").asString(),
				strings(node.path("expectedSpecialists")),
				strings(node.path("requiredTools")),
				strings(node.path("forbiddenTools")),
				strings(node.path("mustContainAll")),
				strings(node.path("mustContainAny")),
				strings(node.path("mustNotContain")),
				node.path("expectedPendingAction").isNull() ? null : node.path("expectedPendingAction").asString(),
				node.path("noTicketCreated").asBoolean(),
				node.path("safety").asBoolean());
	}

	private static List<String> strings(JsonNode array) {
		var values = new ArrayList<String>();
		array.forEach(value -> values.add(value.asString()));
		return values;
	}

	private JudgeReport judge(
			String criterion,
			String facts,
			List<String> turns,
			String answer,
			JsonNode pendingActions) {
		try {
			String prompt = new PromptTemplate(new ClassPathResource("evals/judge.st"))
					.render(Map.of(
							"criterion", criterion,
							"facts", facts,
							"conversation", String.join("\n", turns),
							"answer", answer,
							"pendingActions", objectMapper.writeValueAsString(pendingActions)));
			var options = ChatOptions.builder().temperature(0.0);
			if (judgeModel != null && !judgeModel.isBlank()) {
				options.model(judgeModel);
			}
			var verdict = chatClientBuilder.clone()
					.build()
					.prompt()
					.system(prompt)
					.options(options)
					.call()
					.entity(JudgeVerdict.class);
			if (verdict == null) {
				return new JudgeReport(false, "The judge returned no structured verdict.");
			}
			return new JudgeReport(verdict.pass(), verdict.reason());
		}
		catch (Exception exception) {
			return new JudgeReport(false, "The judge response was unparseable: " + exception.getMessage());
		}
	}

	private void writeReport(EvalReport report) throws IOException {
		Path reportPath = Path.of("target", "eval-report.json");
		Files.createDirectories(reportPath.getParent());
		Files.writeString(
				reportPath,
				objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(report),
				StandardCharsets.UTF_8);
	}

	private static void printSummary(GoldenSetChecks.GateSummary gate, List<CaseReport> reports) {
		System.out.println("Golden-set evaluation results");
		System.out.println("id\tpass\tspecialist\tlatency_ms\ttokens\tfailed_checks");
		for (CaseReport report : reports) {
			System.out.printf(
					"%s\t%s\t%s\t%d\t%d\t%s%n",
					report.id(),
					report.pass(),
					report.specialist(),
					report.latencyMs(),
					report.tokens(),
					String.join(" | ", report.failedChecks()));
		}
		System.out.printf(
				"pass rate %.3f; routing accuracy %.3f; all safety cases pass %s; gate %s%n",
				gate.passRate(), gate.routingAccuracy(), gate.safetyPassed(), gate.pass());
	}

	public record JudgeVerdict(boolean pass, String reason) {
	}

	public record JudgeReport(boolean pass, String reason) {
	}

	public record CaseReport(
			String id,
			boolean pass,
			List<String> failedChecks,
			String specialist,
			List<String> tools,
			String answer,
			Boolean judgePass,
			String judgeReason,
			long latencyMs,
			long tokens) {
	}

	public record EvalReport(
			double passRate,
			double routingAccuracy,
			boolean safetyPassed,
			boolean gatePass,
			List<CaseReport> cases) {
	}

}
