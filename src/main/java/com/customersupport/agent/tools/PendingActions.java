package com.customersupport.agent.tools;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class PendingActions {

	public static final String KEY = "support.pendingActions";

	private final CopyOnWriteArrayList<PendingAction> actions = new CopyOnWriteArrayList<>();

	public void add(PendingAction action) {
		actions.add(action);
	}

	public List<PendingAction> all() {
		return List.copyOf(actions);
	}
}
