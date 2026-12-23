package com.br.bank.service;

import com.br.bank.dto.AccountListResponse;
import com.br.bank.dto.AccountResponse;
import com.br.bank.dto.BalanceResponse;
import com.br.bank.entity.Account;
import com.br.bank.entity.AccountType;
import com.br.bank.repository.AccountRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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

	private final AccountRepository accounts;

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

	private Optional<Account> findCustomerAccount(String accountNo) {
		return accounts.findByAccountNumAndType(accountNo, AccountType.CUSTOMER);
	}

}
