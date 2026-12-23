package com.br.bank.dto;

import com.br.bank.entity.Account;

// 금액은 원 단위. 모의 은행에는 보류 금액이 없어 출금 가능액이 잔액과 같다
public record BalanceResponse(String accountNo, long balance, long availableBalance) {

	public static BalanceResponse from(Account account) {
		return new BalanceResponse(account.getAccountNum(), account.getBalance(), account.getBalance());
	}

}
