package com.br.bank.repository;

import com.br.bank.entity.LedgerEntry;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

	// 거래 1건 = 두 줄이라 거래번호로 여러 줄이 나온다
	List<LedgerEntry> findByBankTranId(String bankTranId);

}
