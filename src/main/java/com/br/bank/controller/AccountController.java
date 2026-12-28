package com.br.bank.controller;

import com.br.bank.dto.AccountListResponse;
import com.br.bank.dto.AccountResponse;
import com.br.bank.dto.AccountTransactionListResponse;
import com.br.bank.dto.BalanceResponse;
import com.br.bank.service.AccountService;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

// 모의 은행 조회 API(가안). 부르는 곳은 모의 오픈뱅킹 하나고 X-API-Key는 ApiKeyFilter가 본다
// 주소는 경로 변수로 둔다. 지표 uri 태그에 계좌번호 대신 틀(/accounts/{no})이 남는다
// TODO(결정필요): 404 응답 본문 모양. 지금은 401처럼 본문 없이 상태 코드만 준다
@RestController
@RequiredArgsConstructor
public class AccountController {

	private final AccountService accountService;

	@GetMapping("/accounts/{no}")
	public ResponseEntity<AccountResponse> getAccount(@PathVariable("no") String accountNo) {
		return ResponseEntity.of(accountService.getAccount(accountNo));
	}

	@GetMapping("/clients/{id}/accounts")
	public AccountListResponse getClientAccounts(@PathVariable("id") String clientId) {
		return accountService.getClientAccounts(clientId);
	}

	@GetMapping("/accounts/{no}/balance")
	public ResponseEntity<BalanceResponse> getBalance(@PathVariable("no") String accountNo) {
		return ResponseEntity.of(accountService.getBalance(accountNo));
	}

	@GetMapping("/accounts/{no}/transactions")
	public ResponseEntity<AccountTransactionListResponse> getTransactions(@PathVariable("no") String accountNo,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) Long cursor) {
		return ResponseEntity.of(accountService.getTransactions(accountNo, from, to, cursor));
	}

	// 기간 · cursor가 없거나 읽을 수 없으면 본문 없는 400
	@ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	public void badRequest() {
	}

}
