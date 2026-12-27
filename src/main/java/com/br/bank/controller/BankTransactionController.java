package com.br.bank.controller;

import com.br.bank.dto.BankTransactionRequest;
import com.br.bank.dto.BankTransactionResponse;
import com.br.bank.service.BankTransactionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

// 모의 은행 거래 API(가안). 부르는 곳은 모의 오픈뱅킹 하나고 X-API-Key는 ApiKeyFilter가 본다
// 업무 결과는 거절까지 모두 HTTP 200이고 본문 bankRspCode로 나눈다. HTTP 오류는 요청 자체가 잘못됐을 때만 준다
// TODO(결정필요): 요청 · 응답 칸 이름과 400 응답 본문 모양. 이름은 조회 API처럼 camelCase, 400은 본문 없음(가안)
@RestController
@RequiredArgsConstructor
public class BankTransactionController {

	private final BankTransactionService bankTransactionService;

	@PostMapping(value = "/accounts/{no}/transactions", params = "command=withdrawal")
	public BankTransactionResponse withdraw(@PathVariable("no") String accountNo,
			@Valid @RequestBody BankTransactionRequest request) {
		return bankTransactionService.withdraw(accountNo, request);
	}

	// 입금과 반환이 함께 쓴다. 은행은 둘을 구분하지 않는다
	@PostMapping(value = "/accounts/{no}/transactions", params = "command=deposit")
	public BankTransactionResponse deposit(@PathVariable("no") String accountNo,
			@Valid @RequestBody BankTransactionRequest request) {
		return bankTransactionService.deposit(accountNo, request);
	}

	// 결과 확정. 기록이 있으면 저장된 결과, 없으면 번호를 닫고 813
	@PostMapping("/transactions/{bankTranId}/settle")
	public BankTransactionResponse settle(
			@PathVariable @Pattern(regexp = BankTransactionRequest.BANK_TRAN_ID) String bankTranId) {
		return bankTransactionService.settle(bankTranId);
	}

	// 예외 메시지에 적요(상대 이름)나 본문 조각이 들어갈 수 있어 예외를 받지도 남기지도 않는다
	@ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class,
			HandlerMethodValidationException.class})
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	public void badRequest() {
	}

}
