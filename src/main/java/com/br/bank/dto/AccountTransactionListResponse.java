package com.br.bank.dto;

import com.br.bank.entity.LedgerEntry;
import java.time.Instant;
import java.util.List;

// 최근 거래부터 한 쪽. nextCursor를 cursor로 다시 보내면 다음 쪽이고, 없으면(null) 마지막 쪽이다
public record AccountTransactionListResponse(List<Item> items, Long nextCursor) {

	// amount는 원장 그대로다. 들어온 돈은 양수, 나간 돈은 음수
	public record Item(String bankTranId, long amount, long balanceAfter, String printContent, Instant createdAt) {

		public static Item from(LedgerEntry entry) {
			return new Item(entry.getBankTranId(), entry.getAmount(), entry.getBalanceAfter(), entry.getPrintContent(),
					entry.getCreatedAt());
		}

	}

}
