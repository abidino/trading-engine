package com.trading.fund.repo;

import com.trading.fund.domain.FundAccount;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FundAccountRepository extends JpaRepository<FundAccount, Long> {
}
