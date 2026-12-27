package com.br.bank.repository;

import com.br.bank.entity.Account;
import com.br.bank.entity.AccountType;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface AccountRepository extends JpaRepository<Account, Long> {

	// 계좌번호(bacnt_no)는 이 은행 안에서 유일하다(uk_bacnt_bacnt_no)
	Optional<Account> findByAccountNum(String accountNum);

	// 거절 이유를 가리는 동안 상태 · 잔액이 바뀌지 않게 줄을 잠그고 읽는다(FOR UPDATE)
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<Account> findForUpdateByAccountNum(String accountNum);

	Optional<Account> findByAccountNumAndType(String accountNum, AccountType type);

	List<Account> findByCustomerIdAndTypeOrderById(String customerId, AccountType type);

}
