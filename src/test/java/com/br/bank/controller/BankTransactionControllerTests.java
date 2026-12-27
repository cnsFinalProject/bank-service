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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
	static final String WITHDRAWAL = "withdrawal";
	static final String DEPOSIT = "deposit";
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

	@Test
	@DisplayName("입금하면 고객 잔액이 늘고 미결제가 줄며 원장 2줄에 각자 적요와 거래 후 잔액이 남는다")
	void 입금_성공() throws Exception {
		assertThat(code(OTHER_ACTIVE_NO, OTHER_TRAN_ID, 500_000)).isEqualTo("000");

		perform(DEPOSIT, ACTIVE_NO, body(TRAN_ID, "300000", "바로바로 테스트삼", "T8")).andExpect(status().isOk())
				.andExpect(content().json("""
						{"bankTranId": "M202612345U000000001", "bankRspCode": "000"}""", JsonCompareMode.STRICT));

		assertThat(balance(ACTIVE_NO)).isEqualTo(5_300_000);
		assertThat(balance(UNSETTLED)).isEqualTo(200_000);
		assertSaved(TRAN_ID, BankTransactionStatus.SUCCEEDED, "000");
		List<LedgerEntry> entries = ledger.findByBankTranId(TRAN_ID);
		assertThat(entries).hasSize(2).allSatisfy(e -> assertThat(e.getType()).isEqualTo(LedgerEntryType.DEPOSIT));
		assertThat(entries).filteredOn(e -> e.getAccountId().equals(accountId(ACTIVE_NO))).singleElement().satisfies(e -> {
			assertThat(e.getAmount()).isEqualTo(300_000);
			assertThat(e.getBalanceAfter()).isEqualTo(5_300_000);
			assertThat(e.getPrintContent()).isEqualTo("바로바로 테스트삼");
		});
		assertThat(entries).filteredOn(e -> e.getAccountId().equals(accountId(UNSETTLED))).singleElement().satisfies(e -> {
			assertThat(e.getAmount()).isEqualTo(-300_000);
			assertThat(e.getBalanceAfter()).isEqualTo(200_000);
			assertThat(e.getPrintContent()).isEqualTo("T8");
		});
	}

	@Test
	@DisplayName("미결제가 0이어도 입금되고 미결제는 마이너스가 된다")
	void 미결제가_0일_때_입금() throws Exception {
		assertThat(code(DEPOSIT, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");

		assertThat(balance(ACTIVE_NO)).isEqualTo(5_300_000);
		assertThat(balance(UNSETTLED)).isEqualTo(-300_000);
	}

	@Test
	@DisplayName("은행 안에서 출금한 돈을 다른 고객에게 입금하면 미결제가 처음 값으로 돌아온다")
	void 출금_뒤_입금() throws Exception {
		long unsettled = balance(UNSETTLED);

		assertThat(code(ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(code(DEPOSIT, OTHER_ACTIVE_NO, OTHER_TRAN_ID, 300_000)).isEqualTo("000");

		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(balance(OTHER_ACTIVE_NO)).isEqualTo(5_300_000);
		assertThat(balance(UNSETTLED)).isEqualTo(unsettled);
	}

	@ParameterizedTest
	@CsvSource({MISSING_NO + ",404", CLOSED_NO + ",410", SUSPENDED_NO + ",423", UNSETTLED + ",422", "INTERNAL_EXTERNAL_IN,422"})
	@DisplayName("없음 404 · 해지 410 · 정지 423 · 내부 계정 422로 입금을 거절하고, 다시 보내도 같은 답이다")
	void 입금_거절(String accountNo, String expected) throws Exception {
		assertRejected(DEPOSIT, accountNo, 300_000, expected);
		assertRejected(DEPOSIT, accountNo, 300_000, expected);
	}

	@Test
	@DisplayName("같은 번호로 입금이 다시 오면 적요가 달라도 첫 결과를 주고, 금액이나 계좌가 다르면 409다. 돈은 한 번만 움직인다")
	void 입금_같은_번호() throws Exception {
		assertThat(code(DEPOSIT, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");

		assertThat(code(DEPOSIT, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(code(DEPOSIT, ACTIVE_NO, body(TRAN_ID, "300000", "바로바로 반환", "T9"))).isEqualTo("000");
		assertThat(code(DEPOSIT, ACTIVE_NO, TRAN_ID, 300_001)).isEqualTo("409");
		assertThat(code(DEPOSIT, OTHER_ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("409");

		assertThat(balance(ACTIVE_NO)).isEqualTo(5_300_000);
		assertThat(balance(OTHER_ACTIVE_NO)).isEqualTo(SEED_BALANCE);
		assertThat(ledger.findByBankTranId(TRAN_ID)).hasSize(2);
		assertSaved(TRAN_ID, BankTransactionStatus.SUCCEEDED, "000");
	}

	@ParameterizedTest
	@CsvSource({"withdrawal,deposit,4700000", "deposit,withdrawal,5300000"})
	@DisplayName("출금에 쓴 번호로 입금하거나 입금에 쓴 번호로 출금하면 409이고 돈은 첫 거래만큼만 움직인다")
	void 다른_종류에_쓴_번호(String first, String second, long expectedBalance) throws Exception {
		assertThat(code(first, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");

		assertThat(code(second, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("409");

		assertThat(balance(ACTIVE_NO)).isEqualTo(expectedBalance);
		assertThat(ledger.findByBankTranId(TRAN_ID)).hasSize(2);
		assertSaved(TRAN_ID, BankTransactionStatus.SUCCEEDED, "000");
	}

	@Test
	@DisplayName("같은 번호 입금 10번이 동시에 와도 모두 000이고 한 번만 입금된다")
	void 입금_같은_번호_동시_10번() throws Exception {
		assertThat(concurrently(10, i -> () -> code(DEPOSIT, ACTIVE_NO, TRAN_ID, 300_000))).containsOnly("000").hasSize(10);

		assertThat(balance(ACTIVE_NO)).isEqualTo(5_300_000);
		assertThat(balance(UNSETTLED)).isEqualTo(-300_000);
		assertThat(ledger.findByBankTranId(TRAN_ID)).hasSize(2);
	}

	// 잠금으로 400이 나오면 같은 번호로 다시 보낸다. 원장 합은 @AfterEach가 본다
	@Test
	@DisplayName("같은 계좌에 출금 10건과 입금 10건이 동시에 와도 모두 끝나고 고객 잔액과 미결제가 맞는다")
	void 출금_입금_동시() throws Exception {
		assertThat(concurrently(20, i -> () -> {
			String code = "400";
			for (int attempt = 0; attempt < 10 && code.equals("400"); attempt++) {
				code = i % 2 == 0 ? code(ACTIVE_NO, "M202612345U%09d".formatted(i), 100_000)
						: code(DEPOSIT, ACTIVE_NO, "M202612345U%09d".formatted(i), 30_000);
			}
			return code;
		})).containsOnly("000").hasSize(20);

		assertThat(balance(ACTIVE_NO)).isEqualTo(4_300_000);
		assertThat(balance(UNSETTLED)).isEqualTo(700_000);
		assertThat(transactions.count()).isEqualTo(20);
	}

	@Test
	@DisplayName("같은 번호가 처리 중이면 입금도 1초쯤 기다린 뒤 400이고 아무것도 저장하지 않는다")
	void 입금_처리_중() throws Exception {
		assertThat(codeWhileOpen(status -> {
			jdbc.update("insert into tb_dlng_t (bank_dlng_id, dmnd_hash, stts_cd) values (?, ?, 'PROCESSING')", TRAN_ID, "a".repeat(64));
			status.setRollbackOnly();
		}, DEPOSIT, ACTIVE_NO, TRAN_ID)).isEqualTo("400");

		assertThat(transactions.count()).isZero();
		assertThat(ledger.findByBankTranId(TRAN_ID)).isEmpty();
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE);
		assertLockWaitRestored();
	}

	// 같은 계좌면 고객 줄에서, 다른 계좌면 고객 입금 뒤 미결제 줄에서 기다린다
	@ParameterizedTest
	@ValueSource(strings = {ACTIVE_NO, OTHER_ACTIVE_NO})
	@DisplayName("출금이 계좌 잠금을 1초 넘게 쥐고 있으면 입금은 400이고 저장된 것이 없으며, 다시 보내면 000이다")
	void 입금_계좌_잠금_대기_초과(String lateAccountNo) throws Exception {
		assertThat(codeWhileOpen(status -> bankTransactionService.withdraw(ACTIVE_NO,
				new BankTransactionRequest(OTHER_TRAN_ID, 300_000, "바로바로 테스트이", "T7")), DEPOSIT, lateAccountNo, TRAN_ID)).isEqualTo("400");

		assertThat(transactions.findById(TRAN_ID)).isEmpty();
		assertThat(ledger.findByBankTranId(TRAN_ID)).isEmpty();
		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
		assertThat(balance(UNSETTLED)).isEqualTo(300_000);
		assertLockWaitRestored();

		assertThat(code(DEPOSIT, lateAccountNo, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(balance(UNSETTLED)).isZero();
	}

	// 중간_실패_롤백과 같은 방법으로 원장 둘째 줄 INSERT를 실패시킨다
	@Test
	@DisplayName("입금 중간에 실패하면 번호 · 잔액 · 원장을 모두 되돌리고, 같은 번호로 다시 보내면 000이다")
	void 입금_중간_실패_롤백() throws Exception {
		List<Long> balances = jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class);
		long entries = ledger.count();

		assertThatThrownBy(() -> bankTransactionService.deposit(ACTIVE_NO,
				new BankTransactionRequest(TRAN_ID, 300_000, "바로바로 테스트이", "가".repeat(21))))
				.isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("memo_cn");

		assertThat(jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class)).isEqualTo(balances);
		assertThat(ledger.count()).isEqualTo(entries);
		assertThat(transactions.count()).isZero();
		assertLockWaitRestored();

		assertThat(code(DEPOSIT, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("000");
		assertThat(balance(ACTIVE_NO)).isEqualTo(5_300_000);
	}

	@Test
	@DisplayName("입금도 0원 · 음수 · 거래번호 형식 오류는 HTTP 400, X-API-Key가 없으면 401이고 저장하지 않는다")
	void 입금_잘못된_요청() throws Exception {
		assertBadRequest(DEPOSIT, body(TRAN_ID, "0", "바로바로 테스트이", "T7"));
		assertBadRequest(DEPOSIT, body(TRAN_ID, "-1", "바로바로 테스트이", "T7"));
		assertBadRequest(DEPOSIT, body("SEED9010000000000001", "1000", "바로바로 테스트이", "T7"));

		mvc.perform(post("/accounts/{no}/transactions?command=deposit", ACTIVE_NO).contentType(MediaType.APPLICATION_JSON)
				.content(body(TRAN_ID, "1000", "바로바로 테스트이", "T7"))).andExpect(status().isUnauthorized());
		assertThat(transactions.count()).isZero();
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE);
	}

	@Test
	@DisplayName("입금 로그에도 거래번호 · 결과 코드 · 금액만 있고 계좌번호 · 예금주 · 적요는 없다")
	void 입금_로그에_개인정보가_없다(CapturedOutput output) throws Exception {
		code(DEPOSIT, ACTIVE_NO, TRAN_ID, 300_000);
		code(DEPOSIT, SUSPENDED_NO, OTHER_TRAN_ID, 300_000);

		assertThat(output).contains("입금: bankTranId=" + TRAN_ID + " bankRspCode=000 amount=300000", "bankRspCode=423");
		assertThat(output).doesNotContain(ACTIVE_NO, SUSPENDED_NO, "테스트", "바로바로");
	}

	@Test
	@DisplayName("기록이 없는 번호를 확정하면 번호를 닫고 813이며, 다시 불러도 813이고 줄은 하나다")
	void 확정_기록_없음() throws Exception {
		performSettle(TRAN_ID).andExpect(status().isOk()).andExpect(content().json("""
				{"bankTranId": "M202612345U000000001", "bankRspCode": "813"}""", JsonCompareMode.STRICT));
		assertThat(settle(TRAN_ID)).isEqualTo("813");

		assertThat(transactions.count()).isEqualTo(1);
		assertClosed(TRAN_ID);
		assertLockWaitRestored();
	}

	@Test
	@DisplayName("같은 번호 확정 10번이 동시에 와도 모두 813이고 줄은 하나다")
	void 확정_동시_10번() throws Exception {
		assertThat(concurrently(10, i -> () -> settle(TRAN_ID))).containsOnly("813").hasSize(10);

		assertThat(transactions.count()).isEqualTo(1);
		assertClosed(TRAN_ID);
	}

	@ParameterizedTest
	@CsvSource({"withdrawal," + ACTIVE_NO + ",300000,000", "deposit," + ACTIVE_NO + ",300000,000",
			"withdrawal," + MISSING_NO + ",1,404", "deposit," + MISSING_NO + ",1,404",
			"withdrawal," + CLOSED_NO + ",1,410", "deposit," + CLOSED_NO + ",1,410",
			"withdrawal," + ACTIVE_NO + ",5000001,422", "deposit," + UNSETTLED + ",1,422",
			"withdrawal," + SUSPENDED_NO + ",1,423", "deposit," + SUSPENDED_NO + ",1,423"})
	@DisplayName("이미 끝난 출금 · 입금을 확정하면 저장된 코드를 주고 기록 · 잔액 · 원장은 그대로다")
	void 확정_이미_끝난_거래(String command, String accountNo, long amount, String expected) throws Exception {
		assertThat(code(command, accountNo, TRAN_ID, amount)).isEqualTo(expected);
		var saved = jdbc.queryForList("select * from tb_dlng_t");
		var balances = jdbc.queryForList("select * from tb_bacnt_m order by sn");
		long entries = ledger.count();

		assertThat(settle(TRAN_ID)).isEqualTo(expected);
		assertThat(settle(TRAN_ID)).isEqualTo(expected);

		assertThat(jdbc.queryForList("select * from tb_dlng_t")).isEqualTo(saved);
		assertThat(jdbc.queryForList("select * from tb_bacnt_m order by sn")).isEqualTo(balances);
		assertThat(ledger.count()).isEqualTo(entries);
		assertLockWaitRestored();
	}

	@ParameterizedTest
	@ValueSource(strings = {WITHDRAWAL, DEPOSIT})
	@DisplayName("닫힌 번호로 늦게 온 출금 · 입금은 여러 번 보내도, 내용이 달라도 813이고 돈은 그대로다")
	void 닫힌_번호로_늦게_온_거래(String command) throws Exception {
		assertThat(settle(TRAN_ID)).isEqualTo("813");

		assertThat(code(command, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("813");
		assertThat(code(command, ACTIVE_NO, TRAN_ID, 300_000)).isEqualTo("813");
		assertThat(code(command, OTHER_ACTIVE_NO, TRAN_ID, 1)).isEqualTo("813");

		assertThat(transactions.count()).isEqualTo(1);
		assertThat(balance(OTHER_ACTIVE_NO)).isEqualTo(SEED_BALANCE);
		assertClosed(TRAN_ID);
		assertLockWaitRestored();
	}

	@Test
	@DisplayName("출금이 커밋 전이면 확정은 1초쯤 기다린 뒤 400이고 저장하지 않으며, 커밋된 뒤 다시 부르면 000이다")
	void 확정_처리_중() throws Exception {
		assertThat(codeWhileOpen(status -> bankTransactionService.withdraw(ACTIVE_NO,
				new BankTransactionRequest(TRAN_ID, 300_000, "바로바로 테스트이", "T7")), () -> settle(TRAN_ID))).isEqualTo("400");
		assertLockWaitRestored();

		assertThat(transactions.count()).isEqualTo(1);
		assertSaved(TRAN_ID, BankTransactionStatus.SUCCEEDED, "000");
		assertThat(settle(TRAN_ID)).isEqualTo("000");
		assertThat(balance(ACTIVE_NO)).isEqualTo(4_700_000);
	}

	@Test
	@DisplayName("앞선 출금이 되돌려지면 기다리던 확정이 813으로 번호를 닫는다")
	void 확정_대기_중_롤백() throws Exception {
		CountDownLatch ready = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			Future<?> withdrawal = pool.submit(() -> tx.executeWithoutResult(status -> {
				bankTransactionService.withdraw(ACTIVE_NO, new BankTransactionRequest(TRAN_ID, 300_000, "바로바로 테스트이", "T7"));
				status.setRollbackOnly();
				ready.countDown();
				await(release);
			}));
			try {
				await(ready);
				Future<String> settle = pool.submit(() -> settle(TRAN_ID));
				// 출금이 열려 있는 동안은 답하지 못하고 기다린다
				assertThatThrownBy(() -> settle.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
				release.countDown();
				assertThat(settle.get(5, TimeUnit.SECONDS)).isEqualTo("813");
			} finally {
				release.countDown();
			}
			withdrawal.get(5, TimeUnit.SECONDS);
		}

		assertThat(transactions.count()).isEqualTo(1);
		assertClosed(TRAN_ID);
	}

	@ParameterizedTest
	@CsvSource({"withdrawal,-1000", "deposit,1000"})
	@DisplayName("#26 확정과 출금 · 입금이 동시에 와도 둘 다 000이고 돈이 한 번 움직이거나, 둘 다 813이고 돈이 안 움직인다")
	void 확정과_거래_동시(String command, long change) throws Exception {
		int succeeded = 0;
		for (int round = 0; round < 30; round++) {
			String bankTranId = "M202612345U%09d".formatted(round);
			int settleFirst = round % 2;
			List<String> codes = concurrently(2, i -> () -> untilDone(
					() -> i == settleFirst ? settle(bankTranId) : code(command, ACTIVE_NO, bankTranId, 1_000)));

			assertThat(codes).isIn(List.of("000", "000"), List.of("813", "813"));
			boolean moved = codes.contains("000");
			assertThat(ledger.findByBankTranId(bankTranId)).hasSize(moved ? 2 : 0);
			succeeded += moved ? 1 : 0;
		}

		assertThat(transactions.count()).isEqualTo(30);
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE + succeeded * change);
		assertThat(balance(UNSETTLED)).isEqualTo(-succeeded * change);
	}

	@ParameterizedTest
	@ValueSource(strings = {"SHORT", "SEED9010000000000001", "M202612345u000000001", "M202612345U0000000012"})
	@DisplayName("확정할 번호의 형식이 틀리면 본문 없는 HTTP 400이고 저장하지 않으며 그 값을 로그에 남기지 않는다")
	void 확정_잘못된_번호(String bankTranId, CapturedOutput output) throws Exception {
		performSettle(bankTranId).andExpect(status().isBadRequest()).andExpect(content().string(""));

		assertThat(transactions.count()).isZero();
		assertThat(output).doesNotContain(bankTranId);
	}

	@Test
	@DisplayName("X-API-Key 없이 확정하면 401이고 저장하지 않는다")
	void 확정_키_없음() throws Exception {
		mvc.perform(post("/transactions/{bankTranId}/settle", TRAN_ID)).andExpect(status().isUnauthorized());

		assertThat(transactions.count()).isZero();
	}

	@Test
	@DisplayName("확정 로그에는 거래번호 · 결과 코드만 있고 계좌번호 · 예금주 · 적요는 없다")
	void 확정_로그에_개인정보가_없다(CapturedOutput output) throws Exception {
		code(ACTIVE_NO, TRAN_ID, 300_000);
		settle(TRAN_ID);
		settle(OTHER_TRAN_ID);
		code(ACTIVE_NO, OTHER_TRAN_ID, 300_000);

		assertThat(output).contains("결과 확정: bankTranId=" + TRAN_ID + " bankRspCode=000",
				"결과 확정: bankTranId=" + OTHER_TRAN_ID + " bankRspCode=813");
		assertThat(output).doesNotContain(ACTIVE_NO, "테스트", "바로바로");
	}

	// 거절은 HTTP 200 + 코드로 답하고, 결과만 저장하며 돈 · 원장은 그대로다
	private void assertRejected(String accountNo, long amount, String expected) throws Exception {
		assertRejected(WITHDRAWAL, accountNo, amount, expected);
	}

	private void assertRejected(String command, String accountNo, long amount, String expected) throws Exception {
		List<Long> before = jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class);

		assertThat(code(command, accountNo, TRAN_ID, amount)).isEqualTo(expected);

		assertSaved(TRAN_ID, BankTransactionStatus.FAILED, expected);
		assertThat(jdbc.queryForList("select blnc from tb_bacnt_m order by sn", Long.class)).isEqualTo(before);
		assertThat(ledger.findByBankTranId(TRAN_ID)).isEmpty();
	}

	// settle이 닫은 줄: FAILED · 813 · 해시 없음. 돈은 시드 그대로다
	private void assertClosed(String bankTranId) {
		assertSaved(bankTranId, BankTransactionStatus.FAILED, "813");
		assertThat(transactions.findById(bankTranId).orElseThrow().getRequestHash()).isNull();
		assertThat(ledger.findByBankTranId(bankTranId)).isEmpty();
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE);
		assertThat(balance(UNSETTLED)).isZero();
	}

	private void assertBadRequest(String body) throws Exception {
		assertBadRequest(WITHDRAWAL, body);
	}

	private void assertBadRequest(String command, String body) throws Exception {
		perform(command, ACTIVE_NO, body).andExpect(status().isBadRequest()).andExpect(content().string(""));
		assertThat(transactions.count()).isZero();
		assertThat(balance(ACTIVE_NO)).isEqualTo(SEED_BALANCE);
	}

	private void assertSaved(String bankTranId, BankTransactionStatus status, String code) {
		assertThat(transactions.findById(bankTranId)).hasValueSatisfying(saved -> {
			assertThat(saved.getStatus()).isEqualTo(status);
			assertThat(saved.getBankRspCode()).isEqualTo(code);
		});
	}

	// 다른 스레드가 work까지 하고 트랜잭션을 연 채로 있는 동안 거래를 보낸다. 1초쯤 기다렸다 답해야 한다
	private String codeWhileOpen(Consumer<TransactionStatus> work, String accountNo, String bankTranId) throws Exception {
		return codeWhileOpen(work, WITHDRAWAL, accountNo, bankTranId);
	}

	private String codeWhileOpen(Consumer<TransactionStatus> work, String command, String accountNo, String bankTranId) throws Exception {
		return codeWhileOpen(work, () -> code(command, accountNo, bankTranId, 300_000));
	}

	private String codeWhileOpen(Consumer<TransactionStatus> work, Callable<String> request) throws Exception {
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
				code = request.call();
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
		return concurrently(count, i -> () -> code(ACTIVE_NO, bankTranId.apply(i), amount));
	}

	private List<String> concurrently(int count, IntFunction<Callable<String>> request) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		List<Future<String>> futures = new ArrayList<>();
		List<String> codes = new ArrayList<>();
		try (ExecutorService pool = Executors.newFixedThreadPool(count)) {
			for (int i = 0; i < count; i++) {
				Callable<String> call = request.apply(i);
				futures.add(pool.submit(() -> {
					await(start);
					return call.call();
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
		return code(WITHDRAWAL, accountNo, bankTranId, amount);
	}

	private String code(String command, String accountNo, String bankTranId, long amount) throws Exception {
		return code(command, accountNo, body(bankTranId, String.valueOf(amount), "바로바로 테스트이", "T7"));
	}

	private String code(String command, String accountNo, String body) throws Exception {
		return bankRspCode(perform(command, accountNo, body));
	}

	private String settle(String bankTranId) throws Exception {
		return bankRspCode(performSettle(bankTranId));
	}

	private ResultActions performSettle(String bankTranId) throws Exception {
		return mvc.perform(post("/transactions/{bankTranId}/settle", bankTranId).header("X-API-Key", KEY));
	}

	private static String bankRspCode(ResultActions result) throws Exception {
		String response = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return response.replaceAll(".*\"bankRspCode\":\"(\\d{3})\".*", "$1");
	}

	// 400(저장한 것 없음)이면 같은 번호로 다시 보내 끝낸다
	private static String untilDone(Callable<String> request) throws Exception {
		String code = "400";
		for (int attempt = 0; attempt < 10 && code.equals("400"); attempt++) {
			code = request.call();
		}
		return code;
	}

	private ResultActions withdraw(String accountNo, String bankTranId, long amount) throws Exception {
		return perform(WITHDRAWAL, accountNo, body(bankTranId, String.valueOf(amount), "바로바로 테스트이", "T7"));
	}

	private ResultActions perform(String command, String accountNo, String body) throws Exception {
		return mvc.perform(post("/accounts/{no}/transactions?command={command}", accountNo, command).header("X-API-Key", KEY)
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
