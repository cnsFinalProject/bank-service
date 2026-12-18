package com.br.bank.entity;

// tb_gnlgr_artcl_t.artcl_type_cd. 출금(고객 → 미결제) / 입금 · 반환(미결제 → 고객) / 시드 초기 잔액(외부 입금 → 고객)
public enum LedgerEntryType {
	WITHDRAW,
	DEPOSIT,
	OPENING
}
