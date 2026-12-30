package com.trading.fund.engine;

import com.trading.fund.domain.FundAccount;
import com.trading.fund.domain.FundPosition;
import com.trading.fund.repo.AgentCallRepository;
import com.trading.fund.repo.AnalystReportRepository;
import com.trading.fund.repo.CandidateRepository;
import com.trading.fund.repo.FundAccountRepository;
import com.trading.fund.repo.FundCycleRepository;
import com.trading.fund.repo.FundEventRepository;
import com.trading.fund.repo.FundMemoRepository;
import com.trading.fund.repo.FundPositionRepository;
import com.trading.fund.repo.LessonRepository;
import com.trading.fund.repo.NavSnapshotRepository;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.fund.repo.TradeRepository;
import com.trading.market.model.Quote;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Owns the fund account and its positions: initialisation, mark-to-market, valuation, reset. */
@Slf4j
@Service
@RequiredArgsConstructor
public class FundLedger {

    private final FundProperties properties;
    private final FundAccountRepository accountRepository;
    private final FundPositionRepository positionRepository;
    private final TradeRepository tradeRepository;
    private final TradeDecisionRepository decisionRepository;
    private final NavSnapshotRepository navRepository;
    private final FundCycleRepository cycleRepository;
    private final AgentCallRepository agentCallRepository;
    private final AnalystReportRepository reportRepository;
    private final CandidateRepository candidateRepository;
    private final FundMemoRepository memoRepository;
    private final LessonRepository lessonRepository;
    private final FundEventRepository eventRepository;

    @Transactional
    public FundAccount account() {
        return accountRepository.findById(FundAccount.SINGLETON_ID).orElseGet(() -> {
            FundAccount a = new FundAccount();
            a.setStartingCash(properties.getStartingCash());
            a.setCash(properties.getStartingCash());
            a.setPeakEquity(properties.getStartingCash());
            a.setBenchmarkSymbol(properties.getBenchmark());
            a.setInceptionAt(Instant.now());
            a.setUpdatedAt(Instant.now());
            log.info("Fund initialised with {} USD, benchmark {}", a.getStartingCash(), a.getBenchmarkSymbol());
            return accountRepository.save(a);
        });
    }

    @Transactional(readOnly = true)
    public List<FundPosition> positions() {
        return positionRepository.findAllByOrderByOpenedAtAsc();
    }

    /** Updates last prices from the quotes and the high-water mark, then returns the valuation. */
    @Transactional
    public FundSnapshot markToMarket(Map<String, Quote> quotes) {
        Instant now = Instant.now();
        List<FundPosition> positions = positionRepository.findAllByOrderByOpenedAtAsc();
        for (FundPosition p : positions) {
            Quote q = quotes.get(p.getSymbol());
            if (q != null && q.price() > 0) {
                p.setLastPrice(BigDecimal.valueOf(q.price()));
                p.setLastPriceAt(q.asOf());
                p.setUpdatedAt(now);
            }
        }
        positionRepository.saveAll(positions);
        FundAccount account = account();
        FundSnapshot snapshot = valuation(account, positions);
        if (snapshot.equity().compareTo(account.getPeakEquity()) > 0) {
            account.setPeakEquity(snapshot.equity());
            account.setUpdatedAt(now);
            accountRepository.save(account);
        }
        return snapshot;
    }

    /** Valuation from the last stored prices (no market call). */
    @Transactional(readOnly = true)
    public FundSnapshot snapshot() {
        return valuation(account(), positionRepository.findAllByOrderByOpenedAtAsc());
    }

    private FundSnapshot valuation(FundAccount account, List<FundPosition> positions) {
        BigDecimal positionsValue = positions.stream().map(FundPosition::marketValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal equity = account.getCash().add(positionsValue);
        Instant now = Instant.now();
        List<FundSnapshot.Holding> holdings = new ArrayList<>();
        for (FundPosition p : positions) {
            double weight = equity.signum() == 0 ? 0 : p.marketValue().doubleValue() / equity.doubleValue() * 100;
            holdings.add(new FundSnapshot.Holding(
                    p.getSymbol(), p.getQuantity(), p.getAvgCost(), p.markPrice(), p.marketValue(),
                    round2(weight), round2(p.unrealizedPnlPct()), p.getStopLoss(), p.getTakeProfit(),
                    p.getSector(), Duration.between(p.getOpenedAt(), now).toDays(), p.getThesis()));
        }
        BigDecimal peak = account.getPeakEquity().max(equity);
        double drawdown = peak.signum() == 0 ? 0 : (1 - equity.doubleValue() / peak.doubleValue()) * 100;
        double totalReturn = (equity.doubleValue() / account.getStartingCash().doubleValue() - 1) * 100;
        return new FundSnapshot(account.getStartingCash(), account.getCash().setScale(2, RoundingMode.HALF_UP),
                positionsValue.setScale(2, RoundingMode.HALF_UP), equity.setScale(2, RoundingMode.HALF_UP),
                peak.setScale(2, RoundingMode.HALF_UP), round2(drawdown), round2(totalReturn), holdings);
    }

    /** Records the benchmark price the fund is measured against, once, at its first valuation. */
    @Transactional
    public void anchorBenchmark(BigDecimal price) {
        FundAccount a = account();
        if (a.getBenchmarkStartPrice() == null && price != null && price.signum() > 0) {
            a.setBenchmarkStartPrice(price);
            a.setUpdatedAt(Instant.now());
            accountRepository.save(a);
            log.info("Benchmark {} anchored at {}", a.getBenchmarkSymbol(), price);
        }
    }

    /** Wipes every fund table and starts a fresh fund with the given capital. */
    @Transactional
    public void reset(BigDecimal startingCash) {
        eventRepository.deleteAllInBatch();
        lessonRepository.deleteAllInBatch();
        memoRepository.deleteAllInBatch();
        navRepository.deleteAllInBatch();
        tradeRepository.deleteAllInBatch();
        decisionRepository.deleteAllInBatch();
        positionRepository.deleteAllInBatch();
        candidateRepository.deleteAllInBatch();
        reportRepository.deleteAllInBatch();
        agentCallRepository.deleteAllInBatch();
        cycleRepository.deleteAllInBatch();
        accountRepository.deleteAllInBatch();
        FundAccount a = new FundAccount();
        a.setStartingCash(startingCash);
        a.setCash(startingCash);
        a.setPeakEquity(startingCash);
        a.setBenchmarkSymbol(properties.getBenchmark());
        a.setInceptionAt(Instant.now());
        a.setUpdatedAt(Instant.now());
        accountRepository.save(a);
        log.warn("Fund reset to {} USD", startingCash);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
