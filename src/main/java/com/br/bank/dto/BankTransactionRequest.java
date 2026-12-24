package com.br.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

// 금액은 원 단위. 0원 · 음수는 트랜잭션 전에 400으로 끝난다(음수 출금은 잔액을 늘린다)
// 적요는 고객 줄 · 미결제 줄에 각각 저장한다. 길이는 원장 칸(memo_cn 20자)에 맞춘다
public record BankTransactionRequest(
		@NotNull @Pattern(regexp = "[A-Z0-9]{20}") String bankTranId,
		@Positive long amount,
		@NotBlank @Size(max = 20) String customerPrintContent,
		@NotBlank @Size(max = 20) String unsettledPrintContent) {
}
