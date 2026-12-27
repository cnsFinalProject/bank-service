package com.br.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

// 금액은 원 단위. 0원 · 음수는 트랜잭션 전에 400으로 끝난다(음수 출금은 잔액을 늘린다)
// 적요는 고객 줄 · 미결제 줄에 각각 저장한다. 길이는 원장 칸(memo_cn 20자)에 맞춘다
// 거래번호는 금결원 은행거래고유번호 규칙(이용기관코드 10자 + U + 9자). 시드 번호(SEED…)는 이 형식이 아니라 여기서 막힌다
public record BankTransactionRequest(
		@NotNull @Pattern(regexp = BANK_TRAN_ID) String bankTranId,
		@Positive long amount,
		@NotBlank @Size(max = 20) String customerPrintContent,
		@NotBlank @Size(max = 20) String unsettledPrintContent) {

	public static final String BANK_TRAN_ID = "[A-Z0-9]{10}U[A-Z0-9]{9}";

}
