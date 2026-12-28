package com.br.bank.repository;

import com.br.bank.entity.LedgerEntry;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

	// 거래 1건 = 두 줄이라 거래번호로 여러 줄이 나온다
	List<LedgerEntry> findByBankTranId(String bankTranId);

	// 시드 시작 잔액 줄(OPENING)은 실제 거래가 아니라 뺀다. to는 포함하지 않는다
	@Query("""
			select e from LedgerEntry e
			where e.accountId = :accountId and e.type <> LedgerEntryType.OPENING
			  and e.createdAt >= :from and e.createdAt < :to and e.id < :beforeId
			order by e.id desc""")
	List<LedgerEntry> findTransactions(Long accountId, Instant from, Instant to, long beforeId, Limit limit);

}
