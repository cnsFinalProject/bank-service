package com.br.bank.service;

import com.br.bank.dto.BankTransactionRequest;
import com.br.bank.dto.BankTransactionResponse;
import com.br.bank.entity.Account;
import com.br.bank.entity.AccountStatus;
import com.br.bank.entity.AccountType;
import com.br.bank.entity.BankTransaction;
import com.br.bank.entity.LedgerEntryType;
import com.br.bank.repository.AccountRepository;
import com.br.bank.repository.BankTransactionCommandRepository;
import com.br.bank.repository.BankTransactionRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 거래 1건 = 한 트랜잭션. 번호 선점 → 고객 잔액 → 미결제 잔액 → 원장 2줄(합 0) → 결과 저장
// 잠그는 순서는 늘 고객 → 내부 계정이다. 섞이면 교착이 생긴다
// 계좌번호 · 예금주 · 적요(상대 이름)는 로그에 남기지 않는다
@Slf4j
@Service
@RequiredArgsConstructor
public class BankTransactionService {

	private static final String UNSETTLED = "INTERNAL_UNSETTLED";
	private static final String SUCCEEDED = "000";
	private static final String MISMATCH = "409";
	private static final String IN_PROGRESS = "400";
	private static final String CLOSED = "813";

	// @Transactional 대신 쓴다. 중복 키로 실패한 트랜잭션을 끝낸 뒤 새 트랜잭션에서 첫 결과를 읽어야 한다
	private final TransactionTemplate tx;
	private final AccountRepository accounts;
	private final BankTransactionRepository transactions;
	private final BankTransactionCommandRepository commands;

	public BankTransactionResponse withdraw(String accountNo, BankTransactionRequest request) {
		return execute(LedgerEntryType.WITHDRAW, accountNo, request);
	}

	// 입금 · 반환(미결제 → 고객)
	public BankTransactionResponse deposit(String accountNo, BankTransactionRequest request) {
		return execute(LedgerEntryType.DEPOSIT, accountNo, request);
	}

	// 결과 확정(P2). 기록이 없으면 번호를 닫아(813) 늦게 온 출금 · 입금이 돈을 움직이지 못하게 한다. 잔액 · 원장은 건드리지 않는다
	// 커밋 전인 거래는 조회에 안 보이므로 조회가 아니라 INSERT를 먼저 한다
	public BankTransactionResponse settle(String bankTranId) {
		String code = inTransaction(() -> {
			commands.insertClosed(bankTranId);
			return CLOSED;
		}, () -> transactions.findById(bankTranId).orElseThrow().getBankRspCode());
		log.info("결과 확정: bankTranId={} bankRspCode={}", bankTranId, code);
		return new BankTransactionResponse(bankTranId, code);
	}

	private BankTransactionResponse execute(LedgerEntryType type, String accountNo, BankTransactionRequest request) {
		boolean deposit = type == LedgerEntryType.DEPOSIT;
		// 지문의 거래 종류. 이미 저장된 출금 기록과 맞아야 하므로 WITHDRAWAL을 바꾸지 않는다
		String hash = requestHash(deposit ? "DEPOSIT" : "WITHDRAWAL", accountNo, request.amount());
		String code = inTransaction(() -> doExecute(type, accountNo, request, hash), () -> replay(request.bankTranId(), hash));
		log.info("{}: bankTranId={} bankRspCode={} amount={}", deposit ? "입금" : "출금", request.bankTranId(), code, request.amount());
		return new BankTransactionResponse(request.bankTranId(), code);
	}

	// 잠금을 1초까지만 기다리는 한 트랜잭션. 같은 번호가 이미 있으면 되돌린 뒤 onDuplicate로 저장된 결과를 읽는다
	private String inTransaction(Supplier<String> work, Supplier<String> onDuplicate) {
		try {
			return tx.execute(status -> {
				commands.limitLockWait();
				try {
					return work.get();
				} finally {
					commands.resetLockWait();
				}
			});
		} catch (DuplicateKeyException e) {
			return onDuplicate.get();
		} catch (PessimisticLockingFailureException e) {
			// 같은 번호가 아직 처리 중이거나, 계좌 잠금을 1초 안에 얻지 못했거나 교착이다
			// 이 요청은 모두 되돌려져 저장된 것이 없다. 같은 bankTranId로 다시 보내면 된다
			return IN_PROGRESS;
		}
	}

	private String doExecute(LedgerEntryType type, String accountNo, BankTransactionRequest request, String hash) {
		String bankTranId = request.bankTranId();
		long amount = request.amount();
		commands.insertProcessing(bankTranId, hash);
		boolean deposit = type == LedgerEntryType.DEPOSIT;
		if (!(deposit ? commands.deposit(accountNo, amount) : commands.withdraw(accountNo, amount))) {
			// 거절도 커밋한다. 같은 번호가 다시 와도 같은 답을 준다
			String code = rejectCode(accountNo);
			commands.markFailed(bankTranId, code);
			return code;
		}
		// 출금 은행과 입금 은행이 다르면 한쪽 미결제는 +, 한쪽은 -다. 그래서 미결제가 모자라도 입금을 거절하지 않는다
		long customerAmount = deposit ? amount : -amount;
		commands.addToInternal(UNSETTLED, -customerAmount);
		commands.insertEntry(bankTranId, type, accountNo, customerAmount, request.customerPrintContent());
		commands.insertEntry(bankTranId, type, UNSETTLED, -customerAmount, request.unsettledPrintContent());
		commands.markSucceeded(bankTranId);
		return SUCCEEDED;
	}

	// 없음 404 → 해지 410 → 정지 423 → 잔액 부족 · 내부 계정 422
	private String rejectCode(String accountNo) {
		Account account = accounts.findForUpdateByAccountNum(accountNo).orElse(null);
		if (account == null) {
			return "404";
		}
		if (account.getType() == AccountType.CUSTOMER && account.getStatus() == AccountStatus.CLOSED) {
			return "410";
		}
		if (account.getType() == AccountType.CUSTOMER && account.getStatus() == AccountStatus.SUSPENDED) {
			return "423";
		}
		return "422";
	}

	// 중복 키는 첫 요청이 커밋된 뒤에만 나므로 결과가 이미 저장돼 있다. 돈은 움직이지 않는다
	private String replay(String bankTranId, String hash) {
		BankTransaction saved = transactions.findById(bankTranId).orElseThrow();
		if (saved.getRequestHash() == null) {
			// settle이 닫은 번호다. 비교할 내용이 없으므로 무엇이 와도 813이다
			return CLOSED;
		}
		return hash.equals(saved.getRequestHash()) ? saved.getBankRspCode() : MISMATCH;
	}

	// 같은 요청인지 가리는 지문: 거래 종류 · 계좌 · 금액. 적요는 돈의 움직임과 상관없어 넣지 않는다
	private static String requestHash(String command, String accountNo, long amount) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest((command + "|" + accountNo + "|" + amount).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256을 쓸 수 없다", e);
		}
	}

}
