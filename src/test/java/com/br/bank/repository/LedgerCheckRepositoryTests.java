package com.br.bank.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.bank.TestcontainersConfiguration;
import com.br.bank.repository.LedgerCheckRepository.LedgerCheck;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

// 은행 A 시드(가짜 이름) 위에서 점검 쿼리가 읽는 값을 본다
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
		"SEED_NAME_01=테스트일", "SEED_NAME_02=테스트이", "SEED_NAME_03=테스트삼", "SEED_NAME_04=테스트사",
		"SEED_NAME_05=테스트오", "SEED_NAME_06=테스트육", "SEED_NAME_07=테스트칠", "SEED_NAME_08=테스트팔"})
@ActiveProfiles({"dev", "bank-a"})
class LedgerCheckRepositoryTests {

	static final LedgerCheck SEED = new LedgerCheck(16, 0, 0, 0, 0);

	@Autowired
	LedgerCheckRepository ledgerCheck;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@AfterEach
	void 시드_상태로_되돌린다() {
		jdbc.update("delete from tb_gnlgr_artcl_t where artcl_type_cd <> 'OPENING'");
		jdbc.update("update tb_bacnt_m a set blnc = (select coalesce(sum(l.amt), 0) from tb_gnlgr_artcl_t l where l.bacnt_sn = a.sn)");
	}

	@Test
	@DisplayName("시드 직후에는 원장 16줄이 모두 맞는다")
	void 시드_직후() {
		assertThat(ledgerCheck.check()).isEqualTo(SEED);
		assertThat(ledgerCheck.check().balanced()).isTrue();
		assertThat(ledgerCheck.findBrokenTransactions()).isEmpty();
		assertThat(ledgerCheck.findBrokenAccounts()).isEmpty();
	}

	@Test
	@DisplayName("원장과 계좌가 비어 있어도 맞는 것이다")
	void 빈_표() {
		tx.executeWithoutResult(status -> {
			status.setRollbackOnly();
			jdbc.update("delete from tb_gnlgr_artcl_t");
			jdbc.update("delete from tb_bacnt_m");

			assertThat(ledgerCheck.check()).isEqualTo(new LedgerCheck(0, 0, 0, 0, 0));
			assertThat(ledgerCheck.check().balanced()).isTrue();
		});
	}

	@Test
	@DisplayName("어긋난 거래와 계좌가 6개면 수는 6이고 목록은 앞의 5개다")
	void 목록은_5개까지() {
		// 원장이 한 줄뿐인 거래. 계좌 잔액도 원장과 달라진다
		jdbc.update("insert into tb_gnlgr_artcl_t (bank_dlng_id, bacnt_sn, amt, aftr_blnc, artcl_type_cd)"
				+ " select concat('M202612345U00000000', right(bacnt_no, 1)), sn, 100, blnc, 'DEPOSIT' from tb_bacnt_m"
				+ " where bacnt_type_cd = 'CUSTOMER' and right(bacnt_no, 1) <= 6");

		assertThat(ledgerCheck.check()).isEqualTo(new LedgerCheck(22, 600, 6, 6, 0));
		assertThat(ledgerCheck.findBrokenTransactions()).containsExactly("M202612345U000000001", "M202612345U000000002",
				"M202612345U000000003", "M202612345U000000004", "M202612345U000000005");
		assertThat(ledgerCheck.findBrokenAccounts()).isEqualTo(jdbc.queryForList(
				"select sn from tb_bacnt_m where bacnt_type_cd = 'CUSTOMER' order by sn limit 5", Long.class));
	}

	@Test
	@DisplayName("다른 트랜잭션이 잔액만 바꾸고 커밋하지 않았으면 기다리지 않고 커밋된 값으로 맞다고 본다")
	void 커밋_전_잔액() {
		try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
			tx.executeWithoutResult(status -> {
				status.setRollbackOnly();
				jdbc.update("update tb_bacnt_m set blnc = blnc + 1");

				assertThat(pool.submit(ledgerCheck::check)).succeedsWithin(3, TimeUnit.SECONDS).isEqualTo(SEED);
			});
		}
	}

}
