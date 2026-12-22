package com.customersupport.agent.eval;

import java.util.Arrays;
import java.util.LinkedHashSet;
import org.springframework.test.context.ActiveProfilesResolver;

public class EvaluationProfilesResolver implements ActiveProfilesResolver {

	@Override
	public String[] resolve(Class<?> testClass) {
		String configured = System.getProperty(
				"spring.profiles.active", System.getenv("SPRING_PROFILES_ACTIVE"));
		var profiles = new LinkedHashSet<String>();
		if (configured != null && !configured.isBlank()) {
			Arrays.stream(configured.split("[,;]"))
					.map(String::trim)
					.filter(profile -> !profile.isEmpty())
					.forEach(profiles::add);
		}
		profiles.add("dev");
		return profiles.toArray(String[]::new);
	}
}
