package com.br.bank.repository;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

// 원장과 잔액이 맞는지 읽기만 한다. 줄을 잠그지 않아 출금 · 입금을 기다리게 하지 않는다
@Repository
@RequiredArgsConstructor
public class LedgerCheckRepository {

	// 거래 1건 = 원장 2줄, 합 0. 시드의 OPENING도 같다
	private static final String BROKEN_TRANSACTIONS = "select bank_dlng_id from tb_gnlgr_artcl_t"
			+ " group by bank_dlng_id having count(*) <> 2 or sum(amt) <> 0";

	// 계좌 잔액 = 그 계좌 원장 합. 원장이 없으면 0이어야 한다
	private static final String BROKEN_ACCOUNTS = "select a.sn from tb_bacnt_m a"
			+ " left join (select bacnt_sn, sum(amt) total from tb_gnlgr_artcl_t group by bacnt_sn) l on l.bacnt_sn = a.sn"
			+ " where a.blnc <> coalesce(l.total, 0)";

	private final JdbcTemplate jdbc;

	// 나눠 읽으면 그 사이 커밋된 거래 때문에 멀쩡한데 어긋나 보인다. 모두 같은 시점을 보게 꼭 한 문장으로 읽는다
	public LedgerCheck check() {
		return jdbc.queryForObject("select"
				+ " (select count(*) from tb_gnlgr_artcl_t) entries,"
				+ " (select coalesce(sum(amt), 0) from tb_gnlgr_artcl_t) ledger_sum,"
				+ " (select count(*) from (" + BROKEN_TRANSACTIONS + ") t) broken_transactions,"
				+ " (select count(*) from (" + BROKEN_ACCOUNTS + ") b) broken_accounts,"
				+ " (select coalesce(sum(blnc), 0) from tb_bacnt_m where bacnt_type_cd = 'UNSETTLED') unsettled",
				(rs, row) -> new LedgerCheck(rs.getLong("entries"), rs.getLong("ledger_sum"),
						rs.getLong("broken_transactions"), rs.getLong("broken_accounts"), rs.getLong("unsettled")));
	}

	// 어긋난 거래번호. 최대 5개
	public List<String> findBrokenTransactions() {
		return jdbc.queryForList(BROKEN_TRANSACTIONS + " order by bank_dlng_id limit 5", String.class);
	}

	// 어긋난 계좌의 일련번호(sn). 최대 5개. 계좌번호는 읽지 않는다
	public List<Long> findBrokenAccounts() {
		return jdbc.queryForList(BROKEN_ACCOUNTS + " order by a.sn limit 5", Long.class);
	}

	public record LedgerCheck(long entries, long ledgerSum, long brokenTransactions, long brokenAccounts, long unsettled) {

		public boolean balanced() {
			return ledgerSum == 0 && brokenTransactions == 0 && brokenAccounts == 0;
		}

	}

}
