package com.br.bank.repository;

import com.br.bank.entity.Account;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {

	// 계좌번호(bacnt_no)는 이 은행 안에서 유일하다(uk_bacnt_bacnt_no)
	Optional<Account> findByAccountNum(String accountNum);

}
