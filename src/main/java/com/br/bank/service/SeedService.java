package com.br.bank.service;

import com.br.bank.config.SeedProperties;
import com.br.bank.entity.AccountStatus;
import com.br.bank.entity.AccountType;
import com.br.bank.repository.AccountRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 앱이 시작할 때 이 은행(bank.code)의 시드(팀원 8명 기준)를 넣는다. local · dev 프로필에만 있고, 그 밖의 프로필에서는 이 빈이 없다
// 계좌 표가 비어 있을 때만 한 트랜잭션으로 넣는다. 이미 있으면 건너뛰어 각자 시험한 잔액 · 거래가 남는다
// 넣을 것: 고객 계좌 8개 · 회사 계좌 2개 · 고객 계좌마다 OPENING 원장 2줄(합 0, P5). 거래 표는 비워 둔다
// 엔티티에 값을 넣는 생성자가 없어 SQL로 넣는다
// 이름 · 계좌번호는 로그 · 예외에 남기지 않는다. 이름이 비면 빠진 환경 변수 이름만 알리고 시작을 멈춘다
@Slf4j
@Service
@Profile({"local", "dev"})
@EnableConfigurationProperties(SeedProperties.class)
public class SeedService implements ApplicationRunner {

	static final int PEOPLE = 8;
	static final String BANK_A = "901";
	static final String BANK_B = "902";
	static final String UNSETTLED = "INTERNAL_UNSETTLED";
	static final String EXTERNAL_IN = "INTERNAL_EXTERNAL_IN";
	static final long MAIN_BALANCE = 5_000_000L;
	static final long OTHER_BALANCE = 1_000_000L;

	private final JdbcTemplate jdbc;
	private final AccountRepository accounts;
	private final SeedProperties seed;
	private final String bankCode;

	public SeedService(JdbcTemplate jdbc, AccountRepository accounts, SeedProperties seed,
			@Value("${bank.code}") String bankCode) {
		this.jdbc = jdbc;
		this.accounts = accounts;
		this.seed = seed;
		this.bankCode = bankCode;
	}

	// 여기서 예외가 나면 Spring이 시작을 멈춘다
	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (accounts.count() > 0) {
			log.info("시드가 이미 있어 건너뛴다");
			return;
		}
		requireNames();

		long total = 0;
		for (int n = 1; n <= PEOPLE; n++) {
			// 환경 변수 앞뒤에 줄바꿈 · 공백이 섞여도 본인인증 이름과 글자 그대로 맞게 한다
			String name = seed.names().get(n - 1).strip();
			insertAccount(accountNum(bankCode, n), AccountType.CUSTOMER, String.format(Locale.ROOT, "C%04d", n),
					name, balance(bankCode, n), status(bankCode, n));
			total += balance(bankCode, n);
		}
		insertAccount(UNSETTLED, AccountType.UNSETTLED, null, "(미결제)", 0, AccountStatus.ACTIVE);
		insertAccount(EXTERNAL_IN, AccountType.EXTERNAL_IN, null, "(외부 입금)", -total, AccountStatus.ACTIVE);

		long externalAfter = 0;
		for (int n = 1; n <= PEOPLE; n++) {
			long amount = balance(bankCode, n);
			externalAfter -= amount;
			insertOpening(bankTranId(bankCode, n), accountNum(bankCode, n), amount, amount);
			insertOpening(bankTranId(bankCode, n), EXTERNAL_IN, -amount, externalAfter);
		}
		log.info("시드를 넣었다: 은행 {} · 고객 계좌 {} · 회사 계좌 2 · 원장 {}줄", bankCode, PEOPLE, PEOPLE * 2);
	}

	private void insertAccount(String accountNum, AccountType type, String customerId, String holderName, long balance,
			AccountStatus status) {
		jdbc.update("insert into tb_bacnt_m (bacnt_no, bacnt_type_cd, cust_id, dpstr_nm, blnc, stts_cd) values (?, ?, ?, ?, ?, ?)",
				accountNum, type.name(), customerId, holderName, balance, status.name());
	}

	// 원장의 bacnt_sn은 방금 넣은 계좌의 일련번호(tb_bacnt_m.sn)다
	private void insertOpening(String bankTranId, String accountNum, long amount, long balanceAfter) {
		jdbc.update("insert into tb_gnlgr_artcl_t (bank_dlng_id, bacnt_sn, amt, aftr_blnc, artcl_type_cd)"
				+ " values (?, (select sn from tb_bacnt_m where bacnt_no = ?), ?, ?, 'OPENING')",
				bankTranId, accountNum, amount, balanceAfter);
	}

	// 빠진 이름을 한 번에 모아 환경 변수 이름만 알린다
	private void requireNames() {
		List<String> missing = new ArrayList<>();
		List<String> names = seed.names() == null ? List.of() : seed.names();
		for (int n = 1; n <= PEOPLE; n++) {
			if (names.size() < n || names.get(n - 1) == null || names.get(n - 1).isBlank()) {
				missing.add(String.format(Locale.ROOT, "SEED_NAME_%02d", n));
			}
		}
		if (!missing.isEmpty()) {
			throw new IllegalStateException("시드를 넣으려면 설정이 필요하다. 비어 있는 환경 변수: " + String.join(", ", missing));
		}
	}

	// 계좌번호: 앞 3자리 = 은행, 끝 6자리 = 사람 번호
	static String accountNum(String bankCode, int n) {
		return String.format(Locale.ROOT, "%s-100-%06d", bankCode, n);
	}

	// 거래번호 20자 = SEED + 은행 코드 + 사람 번호 13자리
	static String bankTranId(String bankCode, int n) {
		return String.format(Locale.ROOT, "SEED%s%013d", bankCode, n);
	}

	// 주계좌 은행은 홀수 번호 901, 짝수 번호 902
	private static long balance(String bankCode, int n) {
		return bankCode.equals(n % 2 == 1 ? BANK_A : BANK_B) ? MAIN_BALANCE : OTHER_BALANCE;
	}

	// 정지는 은행 A의 4번 계좌 하나뿐이다(반환 보류 시연용)
	private static AccountStatus status(String bankCode, int n) {
		return bankCode.equals(BANK_A) && n == 4 ? AccountStatus.SUSPENDED : AccountStatus.ACTIVE;
	}

}
