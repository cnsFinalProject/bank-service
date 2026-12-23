package com.br.bank.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.br.bank.TestcontainersConfiguration;
import com.br.bank.entity.Account;
import com.br.bank.entity.AccountStatus;
import com.br.bank.entity.AccountType;
import com.br.bank.entity.LedgerEntry;
import com.br.bank.entity.LedgerEntryType;
import com.br.bank.repository.AccountRepository;
import com.br.bank.repository.BankTransactionRepository;
import com.br.bank.repository.LedgerEntryRepository;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

// 은행마다 dev 프로필로 띄우면 시작할 때 시드가 실제 DB(Testcontainers)에 들어가는지 본다. 이름은 가짜 값
// local 프로필은 Flyway 계정이 bank_a_mig로 잡혀 있어 테스트 컨테이너와 맞지 않으므로 dev로 띄운다
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
		"SEED_NAME_01=테스트일", "SEED_NAME_02=테스트이", "SEED_NAME_03=테스트삼", "SEED_NAME_04=테스트사",
		"SEED_NAME_05=테스트오", "SEED_NAME_06=테스트육", "SEED_NAME_07=테스트칠", "SEED_NAME_08=테스트팔"})
abstract class SeedServiceIntegrationTests {

	static final List<String> NAMES = List.of("테스트일", "테스트이", "테스트삼", "테스트사", "테스트오", "테스트육", "테스트칠", "테스트팔");

	@Autowired
	SeedService seedService;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	AccountRepository accounts;

	@Autowired
	LedgerEntryRepository ledger;

	@Autowired
	BankTransactionRepository transactions;

	abstract String bankCode();

	// 사람 1~8번 잔액
	abstract List<Long> balances();

	// 사람 1~8번 순서로 쌓인 INTERNAL_EXTERNAL_IN 거래 뒤 잔액
	abstract List<Long> externalBalancesAfter();

	abstract List<String> suspendedAccountNums();

	@Test
	@DisplayName("고객 계좌 8개가 시드 표의 번호 · 고객 ID · 이름 · 잔액으로 들어간다")
	void 고객_계좌_8개() {
		assertThat(accounts.findAll()).filteredOn(a -> a.getType() == AccountType.CUSTOMER).hasSize(8);
		for (int n = 1; n <= 8; n++) {
			Account account = customer(n);
			assertThat(account.getType()).isEqualTo(AccountType.CUSTOMER);
			assertThat(account.getCustomerId()).isEqualTo("C000" + n);
			assertThat(account.getHolderName()).isEqualTo(NAMES.get(n - 1));
			assertThat(account.getBalance()).isEqualTo(balances().get(n - 1));
		}
	}

	@Test
	@DisplayName("회사 계좌 2개가 고객 ID 없이 들어가고 은행 전체 잔액 합이 0이다")
	void 회사_계좌_2개() {
		Account unsettled = accounts.findByAccountNum("INTERNAL_UNSETTLED").orElseThrow();
		Account external = externalIn();

		assertThat(accounts.count()).isEqualTo(10);
		assertThat(unsettled.getType()).isEqualTo(AccountType.UNSETTLED);
		assertThat(unsettled.getHolderName()).isEqualTo("(미결제)");
		assertThat(unsettled.getBalance()).isZero();
		assertThat(external.getType()).isEqualTo(AccountType.EXTERNAL_IN);
		assertThat(external.getHolderName()).isEqualTo("(외부 입금)");
		assertThat(external.getBalance()).isEqualTo(-24_000_000L);
		assertThat(List.of(unsettled, external)).allSatisfy(a -> {
			assertThat(a.getCustomerId()).isNull();
			assertThat(a.getStatus()).isEqualTo(AccountStatus.ACTIVE);
		});
		assertThat(accounts.findAll().stream().mapToLong(Account::getBalance).sum()).isZero();
	}

	@Test
	@DisplayName("정지 계좌는 은행 A의 4번 하나뿐이고 나머지는 모두 정상이다")
	void 정지_계좌() {
		assertThat(accounts.findAll()).filteredOn(a -> a.getStatus() != AccountStatus.ACTIVE)
				.allSatisfy(a -> assertThat(a.getStatus()).isEqualTo(AccountStatus.SUSPENDED))
				.extracting(Account::getAccountNum)
				.containsExactlyElementsOf(suspendedAccountNums());
	}

	@Test
	@DisplayName("고객마다 거래번호 하나에 OPENING 2줄(고객 +, 외부 입금 -)이 있고 거래번호마다 · 은행 전체 합이 0이다")
	void 원장_합_0() {
		for (int n = 1; n <= 8; n++) {
			String bankTranId = "SEED" + bankCode() + "000000000000" + n;
			long balance = balances().get(n - 1);
			Long customerId = customer(n).getId();
			List<LedgerEntry> entries = ledger.findByBankTranId(bankTranId);

			assertThat(bankTranId).hasSize(20);
			assertThat(entries).hasSize(2).allSatisfy(e -> {
				assertThat(e.getType()).isEqualTo(LedgerEntryType.OPENING);
				assertThat(e.getPrintContent()).isNull();
			});
			assertThat(entries.stream().mapToLong(LedgerEntry::getAmount).sum()).isZero();
			assertThat(entries).filteredOn(e -> e.getAccountId().equals(customerId)).singleElement()
					.satisfies(e -> {
						assertThat(e.getAmount()).isEqualTo(balance);
						assertThat(e.getBalanceAfter()).isEqualTo(balance);
					});
			assertThat(entries).filteredOn(e -> e.getAccountId().equals(externalIn().getId())).singleElement()
					.satisfies(e -> assertThat(e.getAmount()).isEqualTo(-balance));
		}
		assertThat(ledger.count()).isEqualTo(16);
		assertThat(ledger.findAll().stream().mapToLong(LedgerEntry::getAmount).sum()).isZero();
	}

	@Test
	@DisplayName("외부 입금 계좌의 거래 뒤 잔액은 사람 순서로 쌓이고 마지막 값이 -24,000,000으로 계좌 잔액과 같다")
	void 외부_입금_누적_잔액() {
		List<Long> after = jdbc.queryForList("select aftr_blnc from tb_gnlgr_artcl_t where bacnt_sn = ? order by sn",
				Long.class, externalIn().getId());

		assertThat(after).containsExactlyElementsOf(externalBalancesAfter());
		assertThat(after.getLast()).isEqualTo(-24_000_000L).isEqualTo(externalIn().getBalance());
	}

	@Test
	@DisplayName("다시 시작해도(시드를 한 번 더 돌려도) 이미 있으면 건너뛰어 줄 수가 그대로고 거래 표는 비어 있다")
	void 두_번_켜도_한_번만() {
		seedService.run(null);

		assertThat(accounts.count()).isEqualTo(10);
		assertThat(ledger.count()).isEqualTo(16);
		assertThat(transactions.count()).isZero();
	}

	private Account customer(int n) {
		return accounts.findByAccountNum(bankCode() + "-100-00000" + n).orElseThrow();
	}

	private Account externalIn() {
		return accounts.findByAccountNum("INTERNAL_EXTERNAL_IN").orElseThrow();
	}

}

@ActiveProfiles({"dev", "bank-a"})
class BankASeedServiceIntegrationTests extends SeedServiceIntegrationTests {

	@Override
	String bankCode() {
		return "901";
	}

	@Override
	List<Long> balances() {
		return List.of(5_000_000L, 1_000_000L, 5_000_000L, 1_000_000L, 5_000_000L, 1_000_000L, 5_000_000L, 1_000_000L);
	}

	@Override
	List<Long> externalBalancesAfter() {
		return List.of(-5_000_000L, -6_000_000L, -11_000_000L, -12_000_000L, -17_000_000L, -18_000_000L, -23_000_000L, -24_000_000L);
	}

	@Override
	List<String> suspendedAccountNums() {
		return List.of("901-100-000004");
	}

}

@ActiveProfiles({"dev", "bank-b"})
class BankBSeedServiceIntegrationTests extends SeedServiceIntegrationTests {

	@Override
	String bankCode() {
		return "902";
	}

	@Override
	List<Long> balances() {
		return List.of(1_000_000L, 5_000_000L, 1_000_000L, 5_000_000L, 1_000_000L, 5_000_000L, 1_000_000L, 5_000_000L);
	}

	@Override
	List<Long> externalBalancesAfter() {
		return List.of(-1_000_000L, -6_000_000L, -7_000_000L, -12_000_000L, -13_000_000L, -18_000_000L, -19_000_000L, -24_000_000L);
	}

	@Override
	List<String> suspendedAccountNums() {
		return List.of();
	}

}
