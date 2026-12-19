package com.br.bank.entity;

// tb_bacnt_m.bacnt_type_cd. 고객 / 미결제(약정계좌 역할) / 외부 입금(시드 초기 잔액의 짝)
public enum AccountType {
	CUSTOMER,
	UNSETTLED,
	EXTERNAL_IN
}
