package com.customersupport.agent.cache;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.ai.chat.model.ToolContext;

/**
 * Per-request flag shared between tools and the semantic cache. Tools mark the request as personalized
 * when they read or change customer data, so that answer is never cached and served to someone else.
 */
public final class CacheabilityTracker {

	public static final String KEY = "support.cacheability";

	private final AtomicBoolean personalized = new AtomicBoolean();

	public void markPersonalized() {
		personalized.set(true);
	}

	public boolean isPersonalized() {
		return personalized.get();
	}

	public static void markPersonalizedIn(ToolContext toolContext) {
		if (toolContext != null && toolContext.getContext().get(KEY) instanceof CacheabilityTracker tracker) {
			tracker.markPersonalized();
		}
	}
}
