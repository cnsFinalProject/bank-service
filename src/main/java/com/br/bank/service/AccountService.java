package com.br.bank.service;

import com.br.bank.dto.AccountListResponse;
import com.br.bank.dto.AccountResponse;
import com.br.bank.dto.AccountTransactionListResponse;
import com.br.bank.dto.BalanceResponse;
import com.br.bank.entity.Account;
import com.br.bank.entity.AccountType;
import com.br.bank.entity.LedgerEntry;
import com.br.bank.repository.AccountRepository;
import com.br.bank.repository.LedgerEntryRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 고객 계좌만 조회한다. 내부 계정은 없는 번호와 똑같이 빈 값이라 있는지 드러나지 않는다
// 정지 · 해지 계좌도 조회된다. 거절은 출금 · 입금(3.6.3)에서 한다
// 계좌번호 · 예금주 · 고객 ID는 로그에 남기지 않는다
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AccountService {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");
	private static final int TRANSACTION_PAGE_SIZE = 25;

	private final AccountRepository accounts;
	private final LedgerEntryRepository ledgerEntries;

	public Optional<AccountResponse> getAccount(String accountNo) {
		Optional<Account> account = findCustomerAccount(accountNo);
		log.info("계좌 조회: {}", account.isPresent() ? "찾음" : "없음");
		return account.map(AccountResponse::from);
	}

	public AccountListResponse getClientAccounts(String clientId) {
		List<AccountResponse> items = accounts.findByCustomerIdAndTypeOrderById(clientId, AccountType.CUSTOMER).stream()
				.map(AccountResponse::from)
				.toList();
		log.info("고객 계좌 목록 조회: {}개", items.size());
		return new AccountListResponse(items);
	}

	public Optional<BalanceResponse> getBalance(String accountNo) {
		Optional<Account> account = findCustomerAccount(accountNo);
		log.info("잔액 조회: {}", account.isPresent() ? "찾음" : "없음");
		return account.map(BalanceResponse::from);
	}

	// from · to는 한국 날짜고 둘 다 포함한다. cursor는 앞 쪽의 nextCursor고 첫 쪽이면 null이다
	public Optional<AccountTransactionListResponse> getTransactions(String accountNo, LocalDate from, LocalDate to,
			Long cursor) {
		Optional<AccountTransactionListResponse> page = findCustomerAccount(accountNo)
				.map(account -> toPage(ledgerEntries.findTransactions(account.getId(),
						from.atStartOfDay(KST).toInstant(), to.plusDays(1).atStartOfDay(KST).toInstant(),
						cursor == null ? Long.MAX_VALUE : cursor, Limit.of(TRANSACTION_PAGE_SIZE + 1))));
		log.info("거래내역 조회: {}", page.map(found -> found.items().size() + "건").orElse("없음"));
		return page;
	}

	// 한 건 더 읽어 다음 쪽이 있는지 본다
	private static AccountTransactionListResponse toPage(List<LedgerEntry> found) {
		List<LedgerEntry> page = found.stream().limit(TRANSACTION_PAGE_SIZE).toList();
		Long nextCursor = found.size() > TRANSACTION_PAGE_SIZE ? page.getLast().getId() : null;
		return new AccountTransactionListResponse(
				page.stream().map(AccountTransactionListResponse.Item::from).toList(), nextCursor);
	}

	private Optional<Account> findCustomerAccount(String accountNo) {
		return accounts.findByAccountNumAndType(accountNo, AccountType.CUSTOMER);
	}

}
