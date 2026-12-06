package com.flowpilot.flowpilot_backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
class FlowpilotBackendApplicationTests {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void startsWithTheOrganizationMigrationApplied() {
		Boolean applied = jdbc.queryForObject("""
				SELECT EXISTS (
				    SELECT 1 FROM flyway_schema_history
				    WHERE version = '1' AND success
				)
				""", Boolean.class);
		assertThat(applied).isTrue();
	}

}
