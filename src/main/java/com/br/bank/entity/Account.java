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

// 이 은행의 계좌 · 예금주 · 잔액. 잔액은 원장 누적과 같아야 한다
// TODO(결정필요): ver(낙관적 잠금 버전)를 어떻게 쓸지. 잔액 변경은 조건부 UPDATE(P4)라 P2 은행 API에서 정한 뒤 매핑한다
@Getter
@Entity
@Table(name = "tb_bacnt_m")
public class Account {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "sn")
	private Long id;

	@Column(name = "bacnt_no", nullable = false, length = 20)
	private String accountNum;

	@Enumerated(EnumType.STRING)
	@Column(name = "bacnt_type_cd", nullable = false, length = 20)
	private AccountType type;

	@Column(name = "cust_id", length = 64)
	private String customerId;

	@Column(name = "dpstr_nm", nullable = false, length = 50)
	private String holderName;

	@Column(name = "blnc", nullable = false)
	private long balance;

	@Enumerated(EnumType.STRING)
	@Column(name = "stts_cd", nullable = false, length = 20)
	private AccountStatus status;

	@Column(name = "crt_dt", insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "mdfcn_dt", insertable = false, updatable = false)
	private Instant updatedAt;

	protected Account() {
	}

}
