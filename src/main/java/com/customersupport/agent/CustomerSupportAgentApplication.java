package com.customersupport.agent;

import com.customersupport.agent.config.SupportProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties(SupportProperties.class)
@EnableScheduling
public class CustomerSupportAgentApplication {

	public static void main(String[] args) {
		SpringApplication.run(CustomerSupportAgentApplication.class, args);
	}

}
