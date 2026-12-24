package com.br.bank.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.br.bank.TestcontainersConfiguration;
import com.br.bank.dto.BankTransactionRequest;
import com.br.bank.entity.BankTransactionStatus;
import com.br.bank.entity.LedgerEntry;
import com.br.bank.entity.LedgerEntryType;
import com.br.bank.repository.AccountRepository;
import com.br.bank.repository.BankTransactionRepository;
import com.br.bank.repository.LedgerEntryRepository;
import com.br.bank.service.BankTransactionService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

// 은행 A 시드(가짜 이름) 위에서 필터 → 컨트롤러 → 실제 DB(Testcontainers)까지 본다. # 번호는 구현 계획의 테스트 번호
// 커밋된 결과와 동시 요청을 보므로 테스트를 트랜잭션으로 감싸지 않는다. 대신 테스트마다 계좌 · 원장을 시드 상태로 되돌린다
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {"MOCK_BANK_API_KEY=" + BankTransactionControllerTests.KEY,
		"SEED_NAME_01=테스트일", "SEED_NAME_02=테스트이", "SEED_NAME_03=테스트삼", "SEED_NAME_04=테스트사",
		"SEED_NAME_05=테스트오", "SEED_NAME_06=테스트육", "SEED_NAME_07=테스트칠", "SEED_NAME_08=테스트팔"})
@ActiveProfiles({"dev", "bank-a"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class BankTransactionControllerTests {

	static final String KEY = "transaction-test-bank-key";
	static final String ACTIVE_NO = "901-100-000001";
	static final String OTHER_ACTIVE_NO = "901-100-000003";
	static final String SUSPENDED_NO = "901-100-000004";
	static final String CLOSED_NO = "901-000-000009";
	static final String MISSING_NO = "901-000-999999";
	static final String UNSETTLED = "INTERNAL_UNSETTLED";
	static final String TRAN_ID = "M202612345U000000001";
	static final String OTHER_TRAN_ID = "M202612345U000000002";
	static final long SEED_BALANCE = 5_000_000;

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	BankTransactionService bankTransactionService;

	@Autowired
	AccountRepository accounts;

	@Autowired
	BankTransactionRepository transactions;

	@Autowired
	LedgerEntryRepository ledger;

	@BeforeEach
	void 시드_상태로_되돌린다() {
		jdbc.update("delete from tb_dlng_t");
		시드_잔액으로_되돌린다();
		jdbc.update("insert ignore into tb_bacnt_m (bacnt_no, bacnt_type_cd, cust_id, dpstr_nm, blnc, stts_cd)"
				+ " values (?, 'CUSTOMER', 'TESTCLOSED', '테스트해지', 0, 'CLOSED')", CLOSED_NO);
	}

	// 어떤 결과든 은행 전체가 맞아야 한다(시드 포함)
	@AfterEach
	void 원장_합은_0이고_잔액은_원장_누적과_같다() {
		assertThat(number("select sum(amt) from tb_gnlgr_artcl_t")).isZero();
		assertThat(number("select sum(blnc) from tb_bacnt_m")).isZero();
		assertThat(number("select count(*) from (select bank_dlng_id from tb_gnlgr_artcl_t group by bank_dlng_id"
				+ " having sum(amt) <> 0 or count(*) <> 2) broken")).isZero();
		assertThat(number("select count(*) from tb_bacnt_m a where a.blnc <>"
				+ " (select coalesce(sum(l.amt), 0) from tb_gnlgr_artcl_t l where l.bacnt_sn = a.sn)")).isZero();
	}

	@Test
	@DisplayName("#1 출금하면 고객 잔액이 줄고 미결제가 늘며 원장 2줄에 각자 적요가 남는다")
	void 출금_성공() throws Exception {
		withdraw(ACTIVE_NO, TRAN_ID, 300_000).andExpect(status().isOk()).andExpect(content().json("""
				{"bankTranId": "M202612345U000000001", "bankRspCode": "000"}""", JsonCompareMode.STRICT));

		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(balance(UNSETTLED)).isEqualTo(300_000);
		assertSaved(TRAN_ID, BankTransactionStatus.SUCCEEDED, "000");
		List<LedgerEntry> entries = ledger.findByBankTranId(TRAN_ID);
		assertThat(entries).hasSize(2).allSatisfy(e -> assertThat(e.getType()).isEqualTo(LedgerEntryType.WITHDRAW));
		assertThat(entries).filteredOn(e -> e.getAccountId().equals(accountId(ACTIVE_NO))).singleElement().satisfies(e -> {
			assertThat(e.getAmount()).isEqualTo(-300_000);
			assertThat(e.getBalanceAfter()).isEqualTo(4_700_000);
			assertThat(e.getPrintContent()).isEqualTo("바로바로 테스트이");
		});
		assertThat(entries).filteredOn(e -> e.getAccountId().equals(accountId(UNSETTLED))).singleElement().satisfies(e -> {
			assertThat(e.getAmount()).isEqualTo(300_000);
			assertThat(e.getBalanceAfter()).isEqualTo(300_000);
			assertThat(e.getPrintContent()).isEqualTo("T7");
		});
	}

	@Test
	@DisplayName("#2 잔액보다 1원 많으면 422로 거절하고, 잔액과 같으면 0원까지 출금된다")
	void 잔액_부족() throws Exception {
		assertRejected(ACTIVE_NO, SEED_BALANCE + 1, "422");

		assertThat(code(ACTIVE_NO, OTHER_TRAN_ID, SEED_BALANCE)).isEqualTo("000");
		assertThat(balance(ACTIVE_NO)).isZero();
	}

	@Test
	@DisplayName("#3 정지 계좌는 잔액이 모자라도 423이다")
	void 정지_계좌() throws Exception {
		assertRejected(SUSPENDED_NO, SEED_BALANCE, "423");
	}

	@Test
	@DisplayName("#3 해지 계좌는 잔액이 모자라도 410이다")
	void 해지_계좌() throws Exception {
		assertRejected(CLOSED_NO, 1, "410");
	}

	@Test
	@DisplayName("#3 없는 계좌는 404 코드로 거절한다")
	void 없는_계좌() throws Exception {
		assertRejected(MISSING_NO, 1, "404");
	}

	@ParameterizedTest
	@ValueSource(strings = {UNSETTLED, "INTERNAL_EXTERNAL_IN"})
	@DisplayName("#20 내부 계정 번호로 출금하면 422로 거절한다")
	void 내부_계정_출금(String internalNo) throws Exception {
		assertRejected(internalNo, 1, "422");
	}

	@ParameterizedTest
	@ValueSource(strings = {"0", "-1", "2.9", "null", "\"만원\""})
	@DisplayName("#21 0원 · 음수 · 원 단위 정수가 아닌 금액은 HTTP 400이고 아무것도 저장하지 않는다")
	void 잘못된_금액(String amount) throws Exception {
		assertBadRequest(body(TRAN_ID, amount, "바로바로 테스트이", "T7"));
	}

	@Test
	@DisplayName("거래번호 · 적요 형식이 틀리거나 본문이 깨지면 HTTP 400이고 로그에 적요가 없다")
	void 잘못된_본문(CapturedOutput output) throws Exception {
		assertBadRequest(body("SHORT", "1000", "바로바로 테스트이", "T7"));
		assertBadRequest(body("SEED9010000000000001", "1000", "바로바로 테스트이", "T7"));
		assertBadRequest(body("M202612345u000000001", "1000", "바로바로 테스트이", "T7"));
		assertBadRequest(body(TRAN_ID, "1000", "바로바로 테스트이테스트이테스트이테스트이", "T7"));
		assertBadRequest(body(TRAN_ID, "1000", "바로바로 테스트이", " "));
		assertBadRequest("{\"customerPrintContent\": \"바로바로 테스트이");

		assertThat(output).doesNotContain("바로바로", "테스트이");
	}

	@Test
	@DisplayName("command가 없거나 모르는 값이면 HTTP 400, X-API-Key가 없으면 401이고 저장하지 않는다")
	void 잘못된_요청() throws Exception {
		String body = body(TRAN_ID, "1000", "바로바로 테스트이", "T7");
		mvc.perform(post("/accounts/{no}/transactions", ACTIVE_NO).header("X-API-Key", KEY)
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
		mvc.perform(post("/accounts/{no}/transactions?command=unknown", ACTIVE_NO).header("X-API-Key", KEY)
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
		mvc.perform(post("/accounts/{no}/transactions?command=withdrawal", ACTIVE_NO)
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());

		assertThat(transactions.count()).isZero();
	}

	@Test
	@DisplayName("#4 같은 번호 · 같은 내용이 다시 오면 첫 결과를 주고 돈은 한 번만 움직인다")
	void 같은_번호_재생() throws Exception {
		assertThat(code(ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(code(ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");

		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(ledger.findByBankTranId(TRAN_ID)).hasSize(2);
	}

	@Test
	@DisplayName("#4 거절된 번호는 나중에 잔액이 충분해져도 첫 거절 그대로다")
	void 거절_재생() throws Exception {
		assertThat(code(ACTIVE_NO, OTHER_TRAN_ID, SEED_BALANCE)).isEqualTo("000");
		assertThat(code(ACTIVE_NO, TRAN_ID, 1)).isEqualTo("422");
		시드_잔액으로_되돌린다();

		assertThat(code(ACTIVE_NO, TRAN_ID, 1)).isEqualTo("422");
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE);
	}

	@Test
	@DisplayName("#5 같은 번호인데 금액이나 계좌가 다르면 409이고 첫 결과는 그대로다")
	void 같은_번호_다른_내용() throws Exception {
		assertThat(code(ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");

		assertThat(code(ACTIVE_NO, TRAN_ID, 300_001)).isEqualTo("409");
		assertThat(code("901-100-000003", TRAN_ID, 300_000)).isEqualTo("409");

		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(balance("901-100-000003")).isEqualTo(SEED_BALANCE);
		assertSaved(TRAN_ID, BankTransactionStatus.SUCCEEDED, "000");
	}

	@Test
	@DisplayName("#6 같은 번호 10번이 동시에 와도 모두 000이고 돈은 한 번만 움직인다")
	void 같은_번호_동시_10번() throws Exception {
		assertThat(concurrently(10, i -> TRAN_ID, 300_000)).containsOnly("000").hasSize(10);

		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(balance(UNSETTLED)).isEqualTo(300_000);
		assertThat(ledger.findByBankTranId(TRAN_ID)).hasSize(2);
	}

	@Test
	@DisplayName("#7 잔액 40만에서 30만 출금 2건이 동시에 오면 1건만 성공하고 잔액 10만이 남는다")
	void 다른_번호_동시_2건() throws Exception {
		assertThat(code(ACTIVE_NO, "M202612345U000000009", 4_600_000)).isEqualTo("000");

		assertThat(concurrently(2, i -> i == 0 ? TRAN_ID : OTHER_TRAN_ID, 300_000)).containsExactlyInAnyOrder("000", "422");

		assertThat(balance(ACTIVE_NO)).isEqualTo(100_000);
	}

	@Test
	@DisplayName("같은 번호가 처리 중이면 1초쯤 기다린 뒤 400이고, 이 요청은 아무것도 저장하지 않는다")
	void 처리_중() throws Exception {
		assertThat(codeWhileOpen(status -> {
			jdbc.update("insert into tb_dlng_t (bank_dlng_id, dmnd_hash, stts_cd) values (?, ?, 'PROCESSING')", TRAN_ID, "a".repeat(64));
			status.setRollbackOnly();
		}, ACTIVE_NO, TRAN_ID)).isEqualTo("400");

		assertThat(transactions.count()).isZero();
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE);
	}

	// 같은 계좌면 고객 줄에서, 다른 계좌면 고객 차감 뒤 미결제 줄에서 기다린다
	@ParameterizedTest
	@ValueSource(strings = {ACTIVE_NO, OTHER_ACTIVE_NO})
	@DisplayName("다른 번호가 계좌 잠금을 1초 넘게 쥐고 있으면 늦은 쪽은 400이고 저장된 것이 없으며, 다시 보내면 000이다")
	void 계좌_잠금_대기_초과(String lateAccountNo) throws Exception {
		assertThat(codeWhileOpen(status -> bankTransactionService.withdraw(ACTIVE_NO,
				new BankTransactionRequest(OTHER_TRAN_ID, 300_000, "바로바로 테스트이", "T7")), lateAccountNo, TRAN_ID)).isEqualTo("400");

		assertSaved(OTHER_TRAN_ID, BankTransactionStatus.SUCCEEDED, "000");
		assertThat(transactions.findById(TRAN_ID)).isEmpty();
		assertThat(ledger.findByBankTranId(TRAN_ID)).isEmpty();
		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(balance(UNSETTLED)).isEqualTo(300_000);
		assertLockWaitRestored();

		assertThat(code(lateAccountNo, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(balance(UNSETTLED)).isEqualTo(600_000);
	}

	// 서비스를 바로 불러 길이 검증을 건너뛴다. 미결제 적요가 칸(20자)보다 길어 원장 둘째 줄 INSERT가 DB에서 실패한다
	@Test
	@DisplayName("고객 차감 뒤 원장 둘째 줄에서 실패하면 모두 되돌리고, 같은 번호로 다시 보내면 한 번만 000이다")
	void 중간_실패_롤백() throws Exception {
		List<Long> balances = jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class);
		long entries = ledger.count();

		assertThatThrownBy(() -> bankTransactionService.withdraw(ACTIVE_NO,
				new BankTransactionRequest(TRAN_ID, 300_000, "바로바로 테스트이", "가".repeat(21))))
				.isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("memo_cn");

		assertThat(jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class)).isEqualTo(balances);
		assertThat(ledger.count()).isEqualTo(entries);
		assertThat(transactions.count()).isZero();
		assertLockWaitRestored();

		assertThat(code(ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(code(ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(ledger.findByBankTranId(TRAN_ID)).hasSize(2);
		assertLockWaitRestored();
	}

	@Test
	@DisplayName("로그에는 거래번호 · 결과 코드 · 금액만 있고 계좌번호 · 예금주 · 적요는 없다")
	void 로그에_개인정보가_없다(CapturedOutput output) throws Exception {
		code(ACTIVE_NO, TRAN_ID, 300_000);
		code(ACTIVE_NO, TRAN_ID, 300_000);
		code(SUSPENDED_NO, OTHER_TRAN_ID, 300_000);

		assertThat(output).contains("bankTranId=" + TRAN_ID + " bankRspCode=000 amount=300000", "bankRspCode=423");
		assertThat(output).doesNotContain(ACTIVE_NO, SUSPENDED_NO, "테스트", "바로바로");
	}

	// 거절은 HTTP 200 + 코드로 답하고, 결과만 저장하며 돈 · 원장은 그대로다
	private void assertRejected(String accountNo, long amount, String expected) throws Exception {
		List<Long> before = jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class);

		assertThat(code(accountNo, TRAN_ID, amount)).isEqualTo(expected);

		assertSaved(TRAN_ID, BankTransactionStatus.FAILED, expected);
		assertThat(jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class)).isEqualTo(before);
		assertThat(ledger.findByBankTranId(TRAN_ID)).isEmpty();
	}

	private void assertBadRequest(String body) throws Exception {
		perform(ACTIVE_NO, body).andExpect(status().isBadRequest()).andExpect(content().string(""));
		assertThat(transactions.count()).isZero();
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE);
	}

	private void assertSaved(String bankTranId, BankTransactionStatus status, String code) {
		assertThat(transactions.findById(bankTranId)).hasValueSatisfying(saved -> {
			assertThat(saved.getStatus()).isEqualTo(status);
			assertThat(saved.getBankRspCode()).isEqualTo(code);
		});
	}

	// 다른 스레드가 work까지 하고 트랜잭션을 연 채로 있는 동안 출금을 보낸다. 1초쯤 기다렸다 답해야 한다
	private String codeWhileOpen(Consumer<TransactionStatus> work, String accountNo, String bankTranId) throws Exception {
		CountDownLatch ready = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		String code;
		try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
			Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
				work.accept(status);
				ready.countDown();
				await(release);
			}));
			try {
				if (!ready.await(5, TimeUnit.SECONDS)) {
					// 작업 스레드가 예외로 끝났으면 그 예외로, 아직 안 끝났으면 TimeoutException으로 실패한다
					first.get(0, TimeUnit.SECONDS);
				}
				long started = System.nanoTime();
				code = code(accountNo, bankTranId, 300_000);
				assertThat((System.nanoTime() - started) / 1_000_000).isBetween(500L, 3_000L);
			} finally {
				release.countDown();
			}
			first.get(5, TimeUnit.SECONDS);
		}
		return code;
	}

	// 풀은 같은 스레드에 방금 쓴 연결을 다시 주므로, 출금에 쓴 연결의 값을 보게 된다
	private void assertLockWaitRestored() {
		assertThat(number("select @@session.innodb_lock_wait_timeout")).isEqualTo(number("select @@global.innodb_lock_wait_timeout"));
	}

	// 모두 준비된 뒤 한꺼번에 보낸다
	private List<String> concurrently(int count, IntFunction<String> bankTranId, long amount) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		List<Future<String>> futures = new ArrayList<>();
		List<String> codes = new ArrayList<>();
		try (ExecutorService pool = Executors.newFixedThreadPool(count)) {
			for (int i = 0; i < count; i++) {
				String id = bankTranId.apply(i);
				futures.add(pool.submit(() -> {
					await(start);
					return code(ACTIVE_NO, id, amount);
				}));
			}
			start.countDown();
			for (Future<String> future : futures) {
				codes.add(future.get());
			}
		}
		return codes;
	}

	// 업무 결과는 코드가 무엇이든 HTTP 200이다
	private String code(String accountNo, String bankTranId, long amount) throws Exception {
		String response = withdraw(accountNo, bankTranId, amount).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.replaceAll(".*\"bankRspCode\":\"(\\d{3})\".*", "$1");
	}

	private ResultActions withdraw(String accountNo, String bankTranId, long amount) throws Exception {
		return perform(accountNo, body(bankTranId, String.valueOf(amount), "바로바로 테스트이", "T7"));
	}

	private ResultActions perform(String accountNo, String body) throws Exception {
		return mvc.perform(post("/accounts/{no}/transactions?command=withdrawal", accountNo).header("X-API-Key", KEY)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private static String body(String bankTranId, String amount, String customerPrintContent, String unsettledPrintContent) {
		return """
				{"bankTranId": "%s", "amount": %s, "customerPrintContent": "%s", "unsettledPrintContent": "%s"}"""
				.formatted(bankTranId, amount, customerPrintContent, unsettledPrintContent);
	}

	private void 시드_잔액으로_되돌린다() {
		jdbc.update("delete from tb_gnlgr_artcl_t where artcl_type_cd <> 'OPENING'");
		jdbc.update("update tb_bacnt_m a set blnc = (select coalesce(sum(l.amt), 0) from tb_gnlgr_artcl_t l where l.bacnt_sn = a.sn)");
	}

	private long balance(String accountNo) {
		return accounts.findByAccountNum(accountNo).orElseThrow().getBalance();
	}

	private Long accountId(String accountNo) {
		return accounts.findByAccountNum(accountNo).orElseThrow().getId();
	}

	private long number(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(5, TimeUnit.SECONDS)) {
				throw new IllegalStateException("5초 안에 신호가 오지 않았다");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

}
