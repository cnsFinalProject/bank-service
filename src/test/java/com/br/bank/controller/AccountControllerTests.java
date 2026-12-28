package com.br.bank.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.br.bank.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.transaction.annotation.Transactional;

// 필터 → 컨트롤러 → 실제 DB(Testcontainers)까지 본다. 데이터는 가짜 값이고 테스트마다 되돌린다
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "MOCK_BANK_API_KEY=" + AccountControllerTests.KEY)
@AutoConfigureMockMvc
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class AccountControllerTests {

	static final String KEY = "account-test-bank-key";
	static final String ACTIVE_NO = "901-000-000001";
	static final String SUSPENDED_NO = "901-000-000002";
	static final String CLOSED_NO = "901-000-000003";
	static final String MISSING_NO = "901-000-999999";
	static final String TRANSACTIONS = "/accounts/{no}/transactions?from=2026-01-10&to=2026-01-11";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void setUp() {
		insert(ACTIVE_NO, "CUSTOMER", "TESTCUST1", "테스트일", 1_000, "ACTIVE");
		insert(SUSPENDED_NO, "CUSTOMER", "TESTCUST1", "테스트일", 2_000, "SUSPENDED");
		insert(CLOSED_NO, "CUSTOMER", "TESTCUST2", "테스트이", 0, "CLOSED");
		insert("INTERNAL_UNSETTLED", "UNSETTLED", null, "(미결제)", 0, "ACTIVE");
		// 표는 내부 계정의 고객 ID를 막지 않으므로, 값이 있어도 목록에서 빠지는지 같이 본다
		insert("INTERNAL_EXTERNAL_IN", "EXTERNAL_IN", "TESTCUST1", "(외부 입금)", -3_000, "ACTIVE");
	}

	@Test
	@DisplayName("계좌를 조회하면 계좌번호 · 예금주 · 상태만 준다")
	void 계좌_조회() throws Exception {
		call("/accounts/{no}", ACTIVE_NO).andExpect(status().isOk()).andExpect(json("""
				{"accountNo": "901-000-000001", "holderName": "테스트일", "status": "ACTIVE"}"""));
	}

	@Test
	@DisplayName("고객 계좌 목록은 그 고객의 고객 계좌만 정지 계좌까지 준다")
	void 고객_계좌_목록() throws Exception {
		call("/clients/{id}/accounts", "TESTCUST1").andExpect(status().isOk()).andExpect(json("""
				{"items": [
				  {"accountNo": "901-000-000001", "holderName": "테스트일", "status": "ACTIVE"},
				  {"accountNo": "901-000-000002", "holderName": "테스트일", "status": "SUSPENDED"}
				]}"""));
	}

	@Test
	@DisplayName("계좌가 없는 고객은 200이고 items가 비어 있다")
	void 계좌_없는_고객() throws Exception {
		call("/clients/{id}/accounts", "NOBODY").andExpect(status().isOk()).andExpect(json("""
				{"items": []}"""));
	}

	@Test
	@DisplayName("잔액을 조회하면 출금 가능액이 잔액과 같다")
	void 잔액_조회() throws Exception {
		call("/accounts/{no}/balance", ACTIVE_NO).andExpect(status().isOk()).andExpect(json("""
				{"accountNo": "901-000-000001", "balance": 1000, "availableBalance": 1000}"""));
	}

	@Test
	@DisplayName("정지 · 해지 계좌도 계좌와 잔액이 조회되고 상태로 알려 준다")
	void 정지_해지_계좌_조회() throws Exception {
		call("/accounts/{no}", SUSPENDED_NO).andExpect(status().isOk()).andExpect(json("""
				{"accountNo": "901-000-000002", "holderName": "테스트일", "status": "SUSPENDED"}"""));
		call("/accounts/{no}", CLOSED_NO).andExpect(status().isOk()).andExpect(json("""
				{"accountNo": "901-000-000003", "holderName": "테스트이", "status": "CLOSED"}"""));
		call("/accounts/{no}/balance", SUSPENDED_NO).andExpect(status().isOk());
	}

	@Test
	@DisplayName("내부 계정 번호와 없는 번호는 계좌 · 잔액 · 거래내역 모두 본문 없는 404로 같다")
	void 내부_계정과_없는_번호는_404() throws Exception {
		for (String uri : new String[] {"/accounts/{no}", "/accounts/{no}/balance", TRANSACTIONS}) {
			for (String no : new String[] {"INTERNAL_UNSETTLED", "INTERNAL_EXTERNAL_IN", MISSING_NO}) {
				call(uri, no).andExpect(status().isNotFound()).andExpect(content().string(""));
			}
		}
	}

	@Test
	@DisplayName("거래내역은 그 계좌의 한국 날짜 기간 안 거래만 최근 것부터 주고 시작 잔액 줄은 뺀다")
	void 거래내역_조회() throws Exception {
		insertEntry(ACTIVE_NO, 1, 100, "DEPOSIT", null, "2026-01-09 14:59:59.999");
		insertEntry(ACTIVE_NO, 2, 1_000, "OPENING", null, "2026-01-10 00:00:00");
		insertEntry(ACTIVE_NO, 3, 500, "DEPOSIT", "월급", "2026-01-09 15:00:00");
		insertEntry(SUSPENDED_NO, 4, 700, "DEPOSIT", null, "2026-01-10 00:00:00");
		insertEntry(ACTIVE_NO, 5, -300, "WITHDRAW", null, "2026-01-11 14:59:59.999");
		insertEntry(ACTIVE_NO, 6, 200, "DEPOSIT", null, "2026-01-11 15:00:00");

		call(TRANSACTIONS, ACTIVE_NO).andExpect(status().isOk()).andExpect(json("""
				{"items": [
				  {"bankTranId": "T000000001U000000005", "amount": -300, "balanceAfter": 1000, "printContent": null, "createdAt": "2026-01-11T14:59:59.999Z"},
				  {"bankTranId": "T000000001U000000003", "amount": 500, "balanceAfter": 1000, "printContent": "월급", "createdAt": "2026-01-09T15:00:00Z"}
				], "nextCursor": null}"""));
	}

	@Test
	@DisplayName("거래내역은 25건씩 주고 nextCursor로 이어 보면 빠지거나 겹치는 줄이 없다")
	void 거래내역_이어보기() throws Exception {
		for (int i = 1; i <= 26; i++) {
			insertEntry(ACTIVE_NO, i, i, "DEPOSIT", null, "2026-01-10 00:00:00");
		}

		String first = call(TRANSACTIONS, ACTIVE_NO).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(JsonPath.<List<Integer>>read(first, "$.items[*].amount")).hasSize(25).startsWith(26).endsWith(2);

		Integer cursor = JsonPath.read(first, "$.nextCursor");
		call(TRANSACTIONS + "&cursor=" + cursor, ACTIVE_NO).andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].amount").value(1))
				.andExpect(jsonPath("$.nextCursor").isEmpty());
	}

	@Test
	@DisplayName("거래내역의 기간이 없거나 날짜 · cursor 모양이 틀리면 본문 없는 400이다")
	void 거래내역_잘못된_요청은_400() throws Exception {
		for (String query : new String[] {"", "?from=2026-01-10", "?from=20260110&to=2026-01-11",
				"?from=2026-01-10&to=2026-01-11&cursor=x"}) {
			call("/accounts/{no}/transactions" + query, ACTIVE_NO).andExpect(status().isBadRequest())
					.andExpect(content().string(""));
		}
	}

	@Test
	@DisplayName("X-API-Key가 없으면 네 주소 모두 401이다")
	void 키가_없으면_401() throws Exception {
		mvc.perform(get("/accounts/{no}", ACTIVE_NO)).andExpect(status().isUnauthorized());
		mvc.perform(get("/clients/{id}/accounts", "TESTCUST1")).andExpect(status().isUnauthorized());
		mvc.perform(get("/accounts/{no}/balance", ACTIVE_NO)).andExpect(status().isUnauthorized());
		mvc.perform(get(TRANSACTIONS, ACTIVE_NO)).andExpect(status().isUnauthorized());
	}

	@Test
	@DisplayName("로그에는 결과와 개수만 있고 계좌번호 · 예금주 · 고객 ID는 없다")
	void 로그에_개인정보가_없다(CapturedOutput output) throws Exception {
		call("/accounts/{no}", ACTIVE_NO);
		call("/accounts/{no}", MISSING_NO);
		call("/clients/{id}/accounts", "TESTCUST1");
		call("/accounts/{no}/balance", ACTIVE_NO);
		call("/accounts/{no}/balance", MISSING_NO);
		insertEntry(ACTIVE_NO, 1, 500, "DEPOSIT", "테스트일", "2026-01-10 00:00:00");
		call(TRANSACTIONS, ACTIVE_NO);
		call(TRANSACTIONS, MISSING_NO);

		assertThat(output).contains("계좌 조회: 찾음", "계좌 조회: 없음", "고객 계좌 목록 조회: 2개", "잔액 조회: 찾음", "잔액 조회: 없음",
				"거래내역 조회: 1건", "거래내역 조회: 없음");
		assertThat(output).doesNotContain(ACTIVE_NO, SUSPENDED_NO, MISSING_NO, "테스트일", "TESTCUST1");
	}

	private ResultActions call(String uri, String value) throws Exception {
		return mvc.perform(get(uri, value).header("X-API-Key", KEY));
	}

	// STRICT라 명세에 없는 칸이 더 나와도 실패한다
	private static ResultMatcher json(String expected) {
		return content().json(expected, JsonCompareMode.STRICT);
	}

	private void insert(String no, String type, String customerId, String holderName, long balance, String status) {
		jdbc.update("insert into tb_bacnt_m (bacnt_no, bacnt_type_cd, cust_id, dpstr_nm, blnc, stts_cd) values (?, ?, ?, ?, ?, ?)",
				no, type, customerId, holderName, balance, status);
	}

	// createdAt은 UTC. 한국 날짜 1월 10일은 UTC 1월 9일 15시에 시작한다
	private void insertEntry(String no, int seq, long amount, String type, String printContent, String createdAt) {
		jdbc.update("""
				insert into tb_gnlgr_artcl_t (bank_dlng_id, bacnt_sn, amt, aftr_blnc, artcl_type_cd, memo_cn, crt_dt)
				select ?, sn, ?, 1000, ?, ?, ? from tb_bacnt_m where bacnt_no = ?""",
				"T000000001U%09d".formatted(seq), amount, type, printContent, createdAt, no);
	}

}
