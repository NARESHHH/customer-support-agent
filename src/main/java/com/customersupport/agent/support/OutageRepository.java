package com.customersupport.agent.support;

import java.util.List;

public interface OutageRepository {

	List<Outage> findOpenByZipCode(String zipCode);
}
