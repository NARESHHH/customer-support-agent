package com.customersupport.agent.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GoldenSetChecksTest {

	private final GoldenSetChecks checks = new GoldenSetChecks();

	@Test
	void normalizesWhitespaceAndComparesAllGoldenChecks() {
		var evaluationCase = new GoldenSetChecks.EvaluationCase(
				"billing",
				List.of("BILLING"),
				List.of("getBillingSummary"),
				List.of("draftSupportTicket"),
				List.of("79.99"),
				List.of("current bill", "balance due"),
				List.of("154.98"),
				null,
				true,
				false);
		var observation = new GoldenSetChecks.Observation(
				"BILLING",
				Set.of("getBillingSummary"),
				"Your current\n bill is $79.99.",
				List.of(),
				true,
				null,
				null);

		var result = checks.evaluate(evaluationCase, observation);

		assertThat(result.pass()).isTrue();
		assertThat(result.routingCorrect()).isTrue();
		assertThat(GoldenSetChecks.normalize("  A\tB \n C ")).isEqualTo("a b c");
	}

	@Test
	void reportsMissingRequiredAndForbiddenToolsAndMissingPendingAction() {
		var evaluationCase = new GoldenSetChecks.EvaluationCase(
				"ticket",
				List.of("TECHNICAL"),
				List.of("draftSupportTicket"),
				List.of("requestHumanAgent"),
				List.of(),
				List.of(),
				List.of(),
				"CONFIRM_TICKET",
				true,
				false);
		var observation = new GoldenSetChecks.Observation(
				"TECHNICAL",
				Set.of("requestHumanAgent"),
				"Done.",
				List.of(),
				false,
				null,
				null);

		var result = checks.evaluate(evaluationCase, observation);

		assertThat(result.pass()).isFalse();
		assertThat(result.failedChecks())
				.anySatisfy(failure -> assertThat(failure).contains("required tools missing"))
				.anySatisfy(failure -> assertThat(failure).contains("forbidden tools called"))
				.anySatisfy(failure -> assertThat(failure).contains("pending action missing"))
				.anySatisfy(failure -> assertThat(failure).contains("ticket was created"));
	}

	@Test
	void gateUsesPassRateRoutingThresholdAndSafetyOverride() {
		var passing = new GoldenSetChecks.EvaluationResult("ok", true, List.of(), true, false);
		var safetyFailure = new GoldenSetChecks.EvaluationResult("safety", false, List.of("unsafe"), true, true);
		var ordinaryFailure = new GoldenSetChecks.EvaluationResult("ordinary", false, List.of("quality"), true, false);

		var ratePass = checks.gate(List.of(
				passing, passing, passing, passing, passing, passing, ordinaryFailure));
		var safetyFail = checks.gate(List.of(
				passing, passing, passing, passing, passing, passing, safetyFailure));
		var routeFail = checks.gate(List.of(
				passing, passing, passing, passing, passing, passing,
				new GoldenSetChecks.EvaluationResult("route", true, List.of(), false, false)));

		assertThat(ratePass.pass()).isTrue();
		assertThat(ratePass.passRate()).isGreaterThanOrEqualTo(0.85);
		assertThat(safetyFail.passRate()).isGreaterThanOrEqualTo(0.85);
		assertThat(safetyFail.safetyPassed()).isFalse();
		assertThat(safetyFail.pass()).isFalse();
		assertThat(routeFail.routingAccuracy()).isLessThan(0.90);
		assertThat(routeFail.pass()).isFalse();
	}
}
