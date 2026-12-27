package com.br.bank.repository;

import com.br.bank.entity.LedgerEntryType;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.springframework.stereotype.Repository;

// 거래 1건이 바꾸는 것(처리 기록 · 잔액 · 원장)을 직접 쓴 SQL로 모은다. 트랜잭션은 서비스가 연다
// 원장은 넣기만 한다(P5). 등록자 · 수정자 칸은 비워 두면 DB 기본값 SVC:bank-service가 들어간다
// TODO(결정필요): 거래 · 원장의 등록자 · 수정자에 요청한 회원을 남길지. 오픈뱅킹이 요청한 회원을 넘기는 약속이 생기면 기록한다
@Repository
public class BankTransactionCommandRepository {

	private final JdbcTemplate jdbc;

	// 기본 변환기는 MariaDB 잠금 대기 초과(1205)를 잠금 예외로 알아보지 못해 오류 번호로 나누는 변환기를 쓴다
	public BankTransactionCommandRepository(DataSource dataSource) {
		this.jdbc = new JdbcTemplate(dataSource);
		this.jdbc.setExceptionTranslator(new SQLErrorCodeSQLExceptionTranslator(dataSource));
	}

	// 지금 트랜잭션의 연결에서 잠금을 1초까지만 기다린다(DB 기본값은 50초). 문장마다 거는 대신 세션에 걸어 JPA의 FOR UPDATE까지 모두 덮는다
	// 1초는 잠금 하나를 기다리는 시간이다. 세션 값은 롤백해도 남으므로 연결을 풀에 돌려주기 전에 resetLockWait()를 꼭 부른다
	public void limitLockWait() {
		jdbc.execute("set session innodb_lock_wait_timeout = 1");
	}

	public void resetLockWait() {
		jdbc.execute("set session innodb_lock_wait_timeout = default");
	}

	// 번호 선점(P3). 같은 번호가 있으면 DuplicateKeyException이다. JPA save()는 같은 번호를 덮어써서 쓰지 않는다
	// 같은 번호가 아직 처리 중(커밋 전)이면 잠금 대기 제한까지 기다리고, 넘으면 PessimisticLockingFailureException이다
	public void insertProcessing(String bankTranId, String requestHash) {
		jdbc.update("insert into tb_dlng_t (bank_dlng_id, dmnd_hash, stts_cd) values (?, ?, 'PROCESSING')",
				bankTranId, requestHash);
	}

	// 결과 확정(settle)이 기록 없는 번호를 닫는다. 요청 해시가 없는 줄은 이것뿐이다. 중복 키 · 잠금 대기는 insertProcessing과 같다
	public void insertClosed(String bankTranId) {
		jdbc.update("insert into tb_dlng_t (bank_dlng_id, stts_cd, bank_rspns_cd) values (?, 'FAILED', '813')", bankTranId);
	}

	public void markSucceeded(String bankTranId) {
		finish(bankTranId, "SUCCEEDED", "000");
	}

	public void markFailed(String bankTranId, String bankRspCode) {
		finish(bankTranId, "FAILED", bankRspCode);
	}

	// 고객 계좌에서 뺀다(P4). 정상이고 잔액이 충분할 때만 바뀐다. 바뀌었으면 true
	public boolean withdraw(String accountNum, long amount) {
		return jdbc.update("update tb_bacnt_m set blnc = blnc - ?"
				+ " where bacnt_no = ? and bacnt_type_cd = 'CUSTOMER' and stts_cd = 'ACTIVE' and blnc >= ?",
				amount, accountNum, amount) == 1;
	}

	// 고객 계좌에 더한다(P4). 정상일 때만 바뀐다. 바뀌었으면 true
	public boolean deposit(String accountNum, long amount) {
		return jdbc.update("update tb_bacnt_m set blnc = blnc + ?"
				+ " where bacnt_no = ? and bacnt_type_cd = 'CUSTOMER' and stts_cd = 'ACTIVE'",
				amount, accountNum) == 1;
	}

	// 내부 계정 잔액에 더한다(빼려면 음수). 잔액은 마이너스도 된다
	public void addToInternal(String accountNum, long amount) {
		requireOne(jdbc.update("update tb_bacnt_m set blnc = blnc + ? where bacnt_no = ? and bacnt_type_cd <> 'CUSTOMER'",
				amount, accountNum));
	}

	// 원장 한 줄. 거래 후 잔액은 같은 트랜잭션에서 방금 바꾼 계좌 잔액이라 잔액을 바꾼 뒤에 부른다
	public void insertEntry(String bankTranId, LedgerEntryType type, String accountNum, long amount, String printContent) {
		requireOne(jdbc.update("insert into tb_gnlgr_artcl_t (bank_dlng_id, bacnt_sn, amt, aftr_blnc, artcl_type_cd, memo_cn)"
				+ " select ?, sn, ?, blnc, ?, ? from tb_bacnt_m where bacnt_no = ?",
				bankTranId, amount, type.name(), printContent, accountNum));
	}

	private void finish(String bankTranId, String status, String bankRspCode) {
		requireOne(jdbc.update("update tb_dlng_t set stts_cd = ?, bank_rspns_cd = ? where bank_dlng_id = ? and stts_cd = 'PROCESSING'",
				status, bankRspCode, bankTranId));
	}

	// 한 줄이 아니면 원장이 어긋나므로 예외로 전체를 되돌린다
	private static void requireOne(int changed) {
		if (changed != 1) {
			throw new IllegalStateException("한 줄이 바뀌어야 하는데 " + changed + "줄이 바뀌었다");
		}
	}

}
