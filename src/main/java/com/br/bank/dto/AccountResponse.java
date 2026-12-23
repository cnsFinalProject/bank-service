package com.br.bank.dto;

import com.br.bank.entity.Account;
import com.br.bank.entity.AccountStatus;

public record AccountResponse(String accountNo, String holderName, AccountStatus status) {

	public static AccountResponse from(Account account) {
		return new AccountResponse(account.getAccountNum(), account.getHolderName(), account.getStatus());
	}

}
