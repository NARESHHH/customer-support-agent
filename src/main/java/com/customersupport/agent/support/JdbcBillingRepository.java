package com.customersupport.agent.support;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcBillingRepository implements BillingRepository {

	private final JdbcClient jdbcClient;

	public JdbcBillingRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Override
	public List<Invoice> findInvoicesByAccountId(String accountId) {
		return jdbcClient.sql("""
						select invoice_id, account_id, due_date, amount_due, status
						from invoices
						where account_id = :accountId
						order by due_date desc
						""")
				.param("accountId", accountId)
				.query((resultSet, rowNumber) -> new Invoice(
						resultSet.getString("invoice_id"),
						resultSet.getString("account_id"),
						resultSet.getDate("due_date").toLocalDate(),
						resultSet.getBigDecimal("amount_due"),
						resultSet.getString("status")))
				.list();
	}
}
