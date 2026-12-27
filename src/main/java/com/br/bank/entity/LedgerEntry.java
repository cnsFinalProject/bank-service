package com.br.bank.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

// 복식 원장 한 줄. 거래 1건 = 서로 다른 계좌 두 줄(합 0). 추가만 한다(P5)
@Getter
@Entity
@Table(name = "tb_gnlgr_artcl_t")
public class LedgerEntry {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "sn")
	private Long id;

	@Column(name = "bank_dlng_id", nullable = false, columnDefinition = "char(20)")
	private String bankTranId;

	// 계좌는 id로만 참조한다
	@Column(name = "bacnt_sn", nullable = false)
	private Long accountId;

	// 빠지는 줄은 음수, 들어가는 줄은 양수
	@Column(name = "amt", nullable = false)
	private long amount;

	@Column(name = "aftr_blnc", nullable = false)
	private long balanceAfter;

	@Enumerated(EnumType.STRING)
	@Column(name = "artcl_type_cd", nullable = false, length = 20)
	private LedgerEntryType type;

	// 통장 적요(print_content). 두 줄이 각자 자기 적요를 갖는다(출금이면 고객 줄 wd_print_content · 미결제 줄 dps_print_content). 시드 줄은 비어 있다
	@Column(name = "memo_cn", length = 20)
	private String printContent;

	@Column(name = "crt_dt", insertable = false, updatable = false)
	private Instant createdAt;

	protected LedgerEntry() {
	}

}
