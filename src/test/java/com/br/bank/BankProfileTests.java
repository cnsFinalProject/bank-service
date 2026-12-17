package com.br.bank;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

// 은행 프로필로 켜면 그 은행 코드로 뜨고 두 은행이 같이 쓰는 표(V1)가 올라간다
abstract class BankProfileTests {

	@Autowired
	JdbcTemplate jdbc;

	@Value("${bank.code}")
	String bankCode;

	@Value("${bank.schema}")
	String schema;

	@Value("${bank.db-account}")
	String dbAccount;

	abstract String expectedCode();

	abstract String expectedSchema();

	abstract String expectedDbAccount();

	@Test
	void startsAsBank() {
		assertThat(bankCode).isEqualTo(expectedCode());
		assertThat(schema).isEqualTo(expectedSchema());
		assertThat(dbAccount).isEqualTo(expectedDbAccount());
		assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema = database() and table_name in ('tb_bacnt_m', 'tb_dlng_t', 'tb_gnlgr_artcl_t')", Integer.class)).isEqualTo(3);
	}

}

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("bank-a")
class BankAProfileTests extends BankProfileTests {

	@Override
	String expectedCode() {
		return "901";
	}

	@Override
	String expectedSchema() {
		return "mockbank_a_db";
	}

	@Override
	String expectedDbAccount() {
		return "bank_a";
	}

}

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("bank-b")
class BankBProfileTests extends BankProfileTests {

	@Override
	String expectedCode() {
		return "902";
	}

	@Override
	String expectedSchema() {
		return "mockbank_b_db";
	}

	@Override
	String expectedDbAccount() {
		return "bank_b";
	}

}
