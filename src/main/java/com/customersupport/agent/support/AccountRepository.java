package com.customersupport.agent.support;

import java.util.Optional;

public interface AccountRepository {

	Optional<Account> findById(String accountId);
}
