package com.br.bank.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

// 은행 거래번호(bank_tran_id)별 처리 기록. 같은 번호가 다시 오면 저장된 결과를 그대로 돌려준다(P3)
@Getter
@Entity
@Table(name = "tb_dlng_t")
public class BankTransaction {

	@Id
	@Column(name = "bank_dlng_id", columnDefinition = "char(20)")
	private String bankTranId;

	// 요청 본문 해시. 결과 확정(settle)이 번호만 닫은 줄은 null
	@Column(name = "dmnd_hash", columnDefinition = "char(64)")
	private String requestHash;

	@Enumerated(EnumType.STRING)
	@Column(name = "stts_cd", nullable = false, length = 20)
	private BankTransactionStatus status;

	// 000 성공 · 거절 코드 · 813 번호 닫음. 처리 중이면 null
	@Column(name = "bank_rspns_cd", columnDefinition = "char(3)")
	private String bankRspCode;

	@Column(name = "crt_dt", insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "mdfcn_dt", insertable = false, updatable = false)
	private Instant updatedAt;

	protected BankTransaction() {
	}

}
