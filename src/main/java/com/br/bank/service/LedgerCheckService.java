package com.br.bank.service;

import com.br.bank.repository.LedgerCheckRepository;
import com.br.bank.repository.LedgerCheckRepository.LedgerCheck;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

// 이 은행의 원장과 잔액이 맞는지 주기마다 점검한다(F-TR-20). 고치지 않고 로그로 알리기만 하며, 어긋난 동안은 매번 ERROR를 남긴다
// 계좌번호 · 예금주 · 적요 · 고객 ID는 로그에 남기지 않는다. 계좌는 일련번호(sn)로만 알린다
@Slf4j
@Service
public class LedgerCheckService {

	private final LedgerCheckRepository ledgerCheck;
	private final String bankCode;

	// 은행 프로필 없이 켜면 은행 코드가 없다
	public LedgerCheckService(LedgerCheckRepository ledgerCheck, @Value("${bank.code:}") String bankCode) {
		this.ledgerCheck = ledgerCheck;
		this.bankCode = bankCode;
	}

	@Scheduled(cron = "${bank.ledger-check-cron}")
	public void check() {
		LedgerCheck result = ledgerCheck.check();
		if (result.balanced()) {
			log.info("원장 점검: 은행={} 원장={}줄 미결제={}", bankCode, result.entries(), result.unsettled());
			return;
		}
		log.error("원장이 어긋났다: 은행={} 원장합={} 어긋난거래={}건 {} 어긋난계좌={}개 {}", bankCode, result.ledgerSum(),
				result.brokenTransactions(), ledgerCheck.findBrokenTransactions(),
				result.brokenAccounts(), ledgerCheck.findBrokenAccounts());
	}

}
