package com.br.bank.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.bank.TestcontainersConfiguration;
import com.br.bank.entity.Account;
import com.br.bank.entity.AccountStatus;
import com.br.bank.entity.AccountType;
import com.br.bank.entity.BankTransaction;
import com.br.bank.entity.BankTransactionStatus;
import com.br.bank.entity.LedgerEntry;
import com.br.bank.entity.LedgerEntryType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

// 엔티티가 Flyway V1 표와 맞는지 본다. ddl-auto=validate라 칸 이름 · 타입이 어긋나면 컨텍스트가 뜨지 않는다
// 데이터는 테스트 안에서 SQL로 넣는다(가짜 값). 각 테스트가 끝나면 되돌린다
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Transactional
class RepositoryMappingTests {

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	AccountRepository accounts;

	@Autowired
	BankTransactionRepository transactions;

	@Autowired
	LedgerEntryRepository ledger;

	@Test
	@DisplayName("계좌 줄을 읽으면 번호 · 유형 · 고객 · 예금주 · 잔액 · 상태 · 시각이 엔티티에 담긴다")
	void 계좌_매핑() {
		jdbc.update("insert into tb_bacnt_m (bacnt_no, bacnt_type_cd, cust_id, dpstr_nm, blnc) values ('901-000-000001', 'CUSTOMER', 'TESTCUST', '테스트', 1000)");

		Account account = accounts.findByAccountNum("901-000-000001").orElseThrow();

		assertThat(account.getId()).isNotNull();
		assertThat(account.getAccountNum()).isEqualTo("901-000-000001");
		assertThat(account.getType()).isEqualTo(AccountType.CUSTOMER);
		assertThat(account.getCustomerId()).isEqualTo("TESTCUST");
		assertThat(account.getHolderName()).isEqualTo("테스트");
		assertThat(account.getBalance()).isEqualTo(1000L);
		assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
		assertThat(account.getCreatedAt()).isNotNull();
		assertThat(account.getUpdatedAt()).isNotNull();
	}

	@Test
	@DisplayName("내부 계좌는 고객 ID 없이 마이너스 잔액으로 읽힌다")
	void 내부_계좌_매핑() {
		jdbc.update("insert into tb_bacnt_m (bacnt_no, bacnt_type_cd, dpstr_nm, blnc) values ('INTERNAL_EXTERNAL_IN', 'EXTERNAL_IN', '테스트 외부입금', -1000)");

		Account account = accounts.findByAccountNum("INTERNAL_EXTERNAL_IN").orElseThrow();

		assertThat(account.getType()).isEqualTo(AccountType.EXTERNAL_IN);
		assertThat(account.getCustomerId()).isNull();
		assertThat(account.getBalance()).isEqualTo(-1000L);
	}

	@Test
	@DisplayName("처리 기록은 거래번호로 찾고 해시 · 상태 · 응답 코드가 담긴다")
	void 처리_기록_매핑() {
		String id = "TESTBANKTRAN00000001";
		String hash = "a".repeat(64);
		jdbc.update("insert into tb_dlng_t (bank_dlng_id, dmnd_hash, stts_cd, bank_rspns_cd) values (?, ?, 'SUCCEEDED', '000')", id, hash);

		BankTransaction tx = transactions.findById(id).orElseThrow();

		assertThat(tx.getRequestHash()).isEqualTo(hash);
		assertThat(tx.getStatus()).isEqualTo(BankTransactionStatus.SUCCEEDED);
		assertThat(tx.getBankRspCode()).isEqualTo("000");
		assertThat(tx.getCreatedAt()).isNotNull();
	}

	@Test
	@DisplayName("원장 두 줄을 읽으면 계좌 id · 금액 · 이후 잔액 · 유형이 담기고 합이 0이다")
	void 원장_매핑() {
		jdbc.update("insert into tb_bacnt_m (bacnt_no, bacnt_type_cd, dpstr_nm, blnc) values ('INTERNAL_EXTERNAL_IN', 'EXTERNAL_IN', '테스트 외부입금', -1000)");
		jdbc.update("insert into tb_bacnt_m (bacnt_no, bacnt_type_cd, cust_id, dpstr_nm, blnc) values ('901-000-000001', 'CUSTOMER', 'TESTCUST', '테스트', 1000)");
		Long external = jdbc.queryForObject("select sn from tb_bacnt_m where bacnt_no = 'INTERNAL_EXTERNAL_IN'", Long.class);
		Long customer = jdbc.queryForObject("select sn from tb_bacnt_m where bacnt_no = '901-000-000001'", Long.class);
		String id = "TESTBANKTRAN00000002";
		jdbc.update("insert into tb_gnlgr_artcl_t (bank_dlng_id, bacnt_sn, amt, aftr_blnc, artcl_type_cd) values (?, ?, -1000, -1000, 'OPENING')", id, external);
		jdbc.update("insert into tb_gnlgr_artcl_t (bank_dlng_id, bacnt_sn, amt, aftr_blnc, artcl_type_cd, memo_cn) values (?, ?, 1000, 1000, 'OPENING', '테스트 적요')", id, customer);

		var entries = ledger.findByBankTranId(id);

		assertThat(entries).hasSize(2)
				.allSatisfy(e -> {
					assertThat(e.getBankTranId()).isEqualTo(id);
					assertThat(e.getType()).isEqualTo(LedgerEntryType.OPENING);
					assertThat(e.getCreatedAt()).isNotNull();
				});
		assertThat(entries.stream().mapToLong(LedgerEntry::getAmount).sum()).isZero();
		LedgerEntry credit = entries.stream().filter(e -> e.getAmount() > 0).findFirst().orElseThrow();
		assertThat(credit.getAccountId()).isEqualTo(customer);
		assertThat(credit.getBalanceAfter()).isEqualTo(1000L);
		assertThat(credit.getPrintContent()).isEqualTo("테스트 적요");
	}

}
