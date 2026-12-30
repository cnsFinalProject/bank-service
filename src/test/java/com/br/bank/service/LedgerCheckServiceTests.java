package com.br.bank.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.bank.TestcontainersConfiguration;
import com.br.bank.dto.BankTransactionRequest;
import com.br.bank.repository.LedgerCheckRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

// 은행 A 시드(가짜 이름) 위에서 점검 메서드를 직접 불러 로그를 본다. 다른 스레드가 커밋한 것도 보므로 테스트를 트랜잭션으로 감싸지 않는다
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
		"SEED_NAME_01=테스트일", "SEED_NAME_02=테스트이", "SEED_NAME_03=테스트삼", "SEED_NAME_04=테스트사",
		"SEED_NAME_05=테스트오", "SEED_NAME_06=테스트육", "SEED_NAME_07=테스트칠", "SEED_NAME_08=테스트팔"})
@ActiveProfiles({"dev", "bank-a"})
@ExtendWith(OutputCaptureExtension.class)
class LedgerCheckServiceTests {

	static final String ACTIVE_NO = "901-100-000001";
	static final String OTHER_ACTIVE_NO = "901-100-000003";
	static final String SUSPENDED_NO = "901-100-000004";
	static final String UNSETTLED = "INTERNAL_UNSETTLED";

	@Autowired
	LedgerCheckService ledgerCheckService;

	@Autowired
	BankTransactionService bankTransactionService;

	@Autowired
	ScheduledTaskHolder scheduledTasks;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@BeforeEach
	@AfterEach
	void 시드_상태로_되돌린다() {
		jdbc.update("delete from tb_dlng_t");
		jdbc.update("delete from tb_gnlgr_artcl_t where artcl_type_cd <> 'OPENING'");
		jdbc.update("update tb_bacnt_m a set blnc = (select coalesce(sum(l.amt), 0) from tb_gnlgr_artcl_t l where l.bacnt_sn = a.sn)");
	}

	@Test
	@DisplayName("시드 직후에는 은행 코드 · 원장 줄 수 · 미결제 잔액을 INFO로 남긴다")
	void 시드_직후(CapturedOutput output) {
		assertBalanced(output, 16, 0);
	}

	@Test
	@DisplayName("원장과 계좌가 비어 있으면 정상이다")
	void 빈_표(CapturedOutput output) {
		tx.executeWithoutResult(status -> {
			status.setRollbackOnly();
			jdbc.update("delete from tb_gnlgr_artcl_t");
			jdbc.update("delete from tb_bacnt_m");

			assertBalanced(output, 0, 0);
		});
	}

	@Test
	@DisplayName("출금 · 입금 · 거절 · 같은 번호 두 번 · 번호 닫기를 섞어도 정상이고, 로그에 계좌번호 · 예금주 · 적요가 없다")
	void 섞은_거래(CapturedOutput output) {
		assertThat(withdraw(ACTIVE_NO, 1, 300_000)).isEqualTo("000");
		assertThat(withdraw(ACTIVE_NO, 1, 300_000)).isEqualTo("000");
		assertThat(deposit(OTHER_ACTIVE_NO, 2, 100_000)).isEqualTo("000");
		assertThat(deposit(SUSPENDED_NO, 3, 100_000)).isEqualTo("423");
		assertThat(bankTransactionService.settle(tranId(4)).bankRspCode()).isEqualTo("813");
		assertThat(withdraw(ACTIVE_NO, 4, 300_000)).isEqualTo("813");

		// 시드 16줄 + 성공한 거래 2건의 4줄, 미결제 = 출금 300,000 - 입금 100,000
		assertBalanced(output, 20, 200_000);
		assertNoPersonalData(output);
	}

	@Test
	@DisplayName("고객 잔액만 바뀌면 계좌 1개만 어긋나고 원장 합과 거래는 정상으로 나온다")
	void 고객_잔액만_바뀜(CapturedOutput output) {
		addToBalance(ACTIVE_NO, 1);

		assertBroken(output, 0, List.of(), List.of(sn(ACTIVE_NO)));
	}

	@Test
	@DisplayName("내부 계정 잔액만 바뀌어도 계좌 1개가 어긋난다")
	void 내부_계정_잔액만_바뀜(CapturedOutput output) {
		addToBalance(UNSETTLED, -1);

		assertBroken(output, 0, List.of(), List.of(sn(UNSETTLED)));
	}

	@Test
	@DisplayName("원장이 한 줄뿐인 거래는 거래 1건으로 잡히고 원장 합도 어긋난다")
	void 원장_한_줄(CapturedOutput output) {
		addEntry(1, ACTIVE_NO, 1_000);

		assertBroken(output, 1_000, List.of(tranId(1)), List.of());
	}

	@Test
	@DisplayName("원장이 두 줄이어도 합이 0이 아니면 어긋난 거래다")
	void 두_줄인데_합이_0이_아님(CapturedOutput output) {
		addEntry(1, ACTIVE_NO, 1_000);
		addEntry(1, UNSETTLED, -900);

		assertBroken(output, 100, List.of(tranId(1)), List.of());
	}

	@Test
	@DisplayName("합이 0이어도 같은 번호가 두 번 들어가 네 줄이면 어긋난 거래다")
	void 합은_0인데_네_줄(CapturedOutput output) {
		for (int i = 0; i < 2; i++) {
			addEntry(1, ACTIVE_NO, 1_000);
			addEntry(1, UNSETTLED, -1_000);
		}

		assertBroken(output, 0, List.of(tranId(1)), List.of());
	}

	@Test
	@DisplayName("두 거래가 서로 상쇄돼 전체 합이 0이어도 어긋난 거래 2건으로 잡힌다")
	void 서로_상쇄된_두_거래(CapturedOutput output) {
		addEntry(1, ACTIVE_NO, 1_000);
		addEntry(2, ACTIVE_NO, -1_000);

		assertBroken(output, 0, List.of(tranId(1), tranId(2)), List.of());
	}

	@Test
	@DisplayName("어긋난 거래가 6건이면 수는 6, 번호는 5개만 남기고, 로그에 계좌번호 · 예금주 · 적요가 없다")
	void 어긋난_거래_6건(CapturedOutput output) {
		for (int n = 1; n <= 6; n++) {
			addEntry(n, ACTIVE_NO, 1_000);
		}

		ledgerCheckService.check();

		assertThat(output).contains("ERROR", "원장이 어긋났다: 은행=901 원장합=6000 어긋난거래=6건 "
				+ List.of(tranId(1), tranId(2), tranId(3), tranId(4), tranId(5)) + " 어긋난계좌=0개 []");
		assertNoPersonalData(output);
	}

	@Test
	@DisplayName("어긋난 채로 있으면 점검할 때마다 ERROR를 남긴다")
	void 매번_알린다(CapturedOutput output) {
		addToBalance(ACTIVE_NO, 1);

		ledgerCheckService.check();
		ledgerCheckService.check();

		assertThat(output.toString().split("원장이 어긋났다", -1)).hasSize(3);
	}

	@Test
	@DisplayName("다른 트랜잭션이 잔액만 바꾸고 커밋하지 않았으면 기다리지 않고 정상으로 끝난다")
	void 커밋_전_잔액(CapturedOutput output) {
		try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
			tx.executeWithoutResult(status -> {
				status.setRollbackOnly();
				addToBalance(ACTIVE_NO, 1);

				assertThat(pool.submit(ledgerCheckService::check)).succeedsWithin(3, TimeUnit.SECONDS);
			});
		}

		assertThat(output).contains("원장 점검: 은행=901 원장=16줄 미결제=0").doesNotContain("ERROR");
	}

	// 점검한 트랜잭션을 연 채로 둔다. 점검이 줄을 잠갔다면 출금이 1초 뒤 400으로 끝난다
	@Test
	@DisplayName("점검이 끝나지 않은 동안에도 출금이 성공한다")
	void 점검_중_출금() {
		try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
			tx.executeWithoutResult(status -> {
				ledgerCheckService.check();

				assertThat(pool.submit(() -> withdraw(ACTIVE_NO, 1, 1_000))).succeedsWithin(3, TimeUnit.SECONDS).isEqualTo("000");
			});
		}
	}

	@Test
	@DisplayName("출금 · 입금이 여러 스레드에서 계속 도는 동안 100번 점검해도 ERROR가 없다")
	void 거래_중_점검(CapturedOutput output) throws Exception {
		AtomicBoolean stop = new AtomicBoolean();
		List<Future<Integer>> workers = new ArrayList<>();
		int succeeded = 0;
		try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
			for (int w = 0; w < 4; w++) {
				int worker = w;
				workers.add(pool.submit(() -> {
					int done = 0;
					for (int i = 0; !stop.get(); i++) {
						int n = worker * 1_000_000 + i;
						String code = worker % 2 == 0 ? withdraw(ACTIVE_NO, n, 1) : deposit(OTHER_ACTIVE_NO, n, 1);
						done += code.equals("000") ? 1 : 0;
					}
					return done;
				}));
			}
			try {
				for (int i = 0; i < 100; i++) {
					ledgerCheckService.check();
				}
			} finally {
				stop.set(true);
			}
			for (Future<Integer> worker : workers) {
				succeeded += worker.get(5, TimeUnit.SECONDS);
			}
		}

		assertThat(succeeded).isPositive();
		assertThat(output).contains("원장 점검: 은행=901").doesNotContain("ERROR", "원장이 어긋났다");
	}

	@Test
	@DisplayName("cron이 \"-\"이면 예약된 작업이 없다")
	void 점검_끄기() {
		assertThat(scheduledTasks.getScheduledTasks()).isEmpty();
	}

	// 테스트 설정이 덮기 전의 main 설정값을 읽는다
	@Test
	@DisplayName("기본 설정으로 켜면 10분마다 점검한다")
	void 기본_주기() throws Exception {
		Object cron = new YamlPropertySourceLoader().load("main", new ClassPathResource("application.yaml")).getFirst()
				.getProperty("bank.ledger-check-cron");

		new ApplicationContextRunner().withUserConfiguration(SchedulingConfig.class)
				.withBean(LedgerCheckRepository.class, () -> new LedgerCheckRepository(jdbc))
				.withBean(LedgerCheckService.class)
				.withPropertyValues("bank.ledger-check-cron=" + cron)
				.run(context -> assertThat(context.getBean(ScheduledTaskHolder.class).getScheduledTasks()).singleElement()
						.satisfies(task -> assertThat(((CronTask) task.getTask()).getExpression()).isEqualTo("0 */10 * * * *")));
	}

	@EnableScheduling
	static class SchedulingConfig {
	}

	private void assertBalanced(CapturedOutput output, long entries, long unsettled) {
		ledgerCheckService.check();

		assertThat(output).contains("INFO", "원장 점검: 은행=901 원장=" + entries + "줄 미결제=" + unsettled + System.lineSeparator())
				.doesNotContain("ERROR", "원장이 어긋났다");
	}

	private void assertBroken(CapturedOutput output, long ledgerSum, List<String> bankTranIds, List<Long> accountSns) {
		ledgerCheckService.check();

		assertThat(output).contains("ERROR", "원장이 어긋났다: 은행=901 원장합=" + ledgerSum
				+ " 어긋난거래=" + bankTranIds.size() + "건 " + bankTranIds
				+ " 어긋난계좌=" + accountSns.size() + "개 " + accountSns + System.lineSeparator())
				.doesNotContain("원장 점검:");
	}

	private static void assertNoPersonalData(CapturedOutput output) {
		assertThat(output).doesNotContain("901-100-", "INTERNAL_", "테스트", "바로바로", "C000");
	}

	private String withdraw(String accountNo, int n, long amount) {
		return bankTransactionService.withdraw(accountNo, request(n, amount)).bankRspCode();
	}

	private String deposit(String accountNo, int n, long amount) {
		return bankTransactionService.deposit(accountNo, request(n, amount)).bankRspCode();
	}

	private static BankTransactionRequest request(int n, long amount) {
		return new BankTransactionRequest(tranId(n), amount, "바로바로 테스트이", "T7");
	}

	private static String tranId(int n) {
		return "M202612345U%09d".formatted(n);
	}

	private void addToBalance(String accountNo, long amount) {
		jdbc.update("update tb_bacnt_m set blnc = blnc + ? where bacnt_no = ?", amount, accountNo);
	}

	// 거래만 어긋나게 원장 한 줄과 잔액을 같이 바꾼다
	private void addEntry(int n, String accountNo, long amount) {
		addToBalance(accountNo, amount);
		jdbc.update("insert into tb_gnlgr_artcl_t (bank_dlng_id, bacnt_sn, amt, aftr_blnc, artcl_type_cd, memo_cn)"
				+ " select ?, sn, ?, blnc, 'DEPOSIT', '바로바로 테스트이' from tb_bacnt_m where bacnt_no = ?", tranId(n), amount, accountNo);
	}

	private long sn(String accountNo) {
		return jdbc.queryForObject("select sn from tb_bacnt_m where bacnt_no = ?", Long.class, accountNo);
	}

}
