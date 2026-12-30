package com.trading.fund.web;

import com.trading.fund.agent.MacroAnalystAgent;
import com.trading.fund.domain.AgentCall;
import com.trading.fund.domain.AnalystReport;
import com.trading.fund.domain.Candidate;
import com.trading.fund.domain.CycleType;
import com.trading.fund.domain.FundAccount;
import com.trading.fund.domain.FundCycle;
import com.trading.fund.domain.FundEvent;
import com.trading.fund.domain.FundMemo;
import com.trading.fund.domain.Lesson;
import com.trading.fund.domain.NavSnapshot;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeDecision;
import com.trading.fund.engine.FundLedger;
import com.trading.fund.engine.FundOrchestrator;
import com.trading.fund.engine.FundProperties;
import com.trading.fund.engine.FundSnapshot;
import com.trading.fund.engine.MarketService;
import com.trading.fund.repo.AgentCallRepository;
import com.trading.fund.repo.AnalystReportRepository;
import com.trading.fund.repo.CandidateRepository;
import com.trading.fund.repo.FundCycleRepository;
import com.trading.fund.repo.FundEventRepository;
import com.trading.fund.repo.FundMemoRepository;
import com.trading.fund.repo.LessonRepository;
import com.trading.fund.repo.NavSnapshotRepository;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.fund.repo.TradeRepository;
import com.trading.llm.LlmClient;
import com.trading.llm.LlmRequest;
import com.trading.market.MarketProperties;
import com.trading.market.model.Quote;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Read API for the dashboard plus the operational endpoints (tick, manual run, reset). */
@Slf4j
@RestController
@RequestMapping("/api/v1/fund")
@RequiredArgsConstructor
public class FundController {

    private final FundProperties props;
    private final MarketProperties marketProperties;
    private final LlmClient llm;
    private final FundLedger ledger;
    private final FundOrchestrator orchestrator;
    private final MarketService market;
    private final FundCycleRepository cycleRepository;
    private final AgentCallRepository callRepository;
    private final AnalystReportRepository reportRepository;
    private final TradeDecisionRepository decisionRepository;
    private final TradeRepository tradeRepository;
    private final NavSnapshotRepository navRepository;
    private final CandidateRepository candidateRepository;
    private final LessonRepository lessonRepository;
    private final FundMemoRepository memoRepository;
    private final FundEventRepository eventRepository;

    // ------------------------------------------------------------------ overview

    public record Overview(
            BigDecimal startingCash, BigDecimal cash, BigDecimal positionsValue, BigDecimal equity,
            BigDecimal peakEquity, double totalReturnPct, double drawdownPct, Instant inceptionAt,
            String benchmarkSymbol, BigDecimal benchmarkStartPrice, BigDecimal benchmarkPrice,
            BigDecimal benchmarkEquity, Double benchmarkReturnPct, BigDecimal realizedPnl, BigDecimal commissionsPaid,
            long llmCalls, BigDecimal llmCostUsd, boolean busy, boolean live,
            List<FundSnapshot.Holding> holdings, FundMemo latestMemo, AnalystReport marketBrief,
            List<FundCycle> recentCycles) {
    }

    @GetMapping("/overview")
    public Overview overview() {
        FundAccount account = ledger.account();
        FundSnapshot fund;
        BigDecimal benchPrice = null;
        boolean live = false;
        try {
            Set<String> symbols = new HashSet<>();
            ledger.positions().forEach(p -> symbols.add(p.getSymbol()));
            symbols.add(account.getBenchmarkSymbol());
            Map<String, Quote> quotes = market.quotes(symbols);
            fund = ledger.markToMarket(quotes);
            Quote bq = quotes.get(account.getBenchmarkSymbol());
            benchPrice = bq == null ? null : BigDecimal.valueOf(bq.price());
            live = true;
        } catch (Exception e) {
            log.warn("overview: live quotes unavailable, using stored prices: {}", e.getMessage());
            fund = ledger.snapshot();
        }
        BigDecimal benchEquity = null;
        Double benchReturn = null;
        if (benchPrice != null && account.getBenchmarkStartPrice() != null) {
            benchEquity = account.getStartingCash().multiply(benchPrice)
                    .divide(account.getBenchmarkStartPrice(), 2, RoundingMode.HALF_UP);
            benchReturn = round2((benchPrice.doubleValue() / account.getBenchmarkStartPrice().doubleValue() - 1) * 100);
        }
        FundMemo latestMemo = memoRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 1)).stream()
                .findFirst().orElse(null);
        return new Overview(account.getStartingCash(), fund.cash(), fund.positionsValue(), fund.equity(),
                fund.peakEquity(), fund.totalReturnPct(), fund.drawdownPct(), account.getInceptionAt(),
                account.getBenchmarkSymbol(), account.getBenchmarkStartPrice(), benchPrice, benchEquity, benchReturn,
                tradeRepository.totalRealizedPnl(), tradeRepository.totalCommission(),
                callRepository.totalCalls(), callRepository.totalCost(),
                orchestrator.isBusy(), live, fund.holdings(), latestMemo,
                reportRepository.findFirstBySymbolAndAgentAndCreatedAtAfterOrderByCreatedAtDesc(
                        MacroAnalystAgent.MARKET_SYMBOL, MacroAnalystAgent.NAME, Instant.EPOCH).orElse(null),
                cycleRepository.findByTypeNotOrderByStartedAtDesc(CycleType.RISK_CHECK, PageRequest.of(0, 5)));
    }

    @GetMapping("/nav")
    public List<NavSnapshot> nav() {
        return navRepository.findAllByOrderByAsOfDateAsc();
    }

    @GetMapping("/trades")
    public List<Trade> trades(@RequestParam(defaultValue = "200") int limit) {
        return tradeRepository.findAllByOrderByExecutedAtDesc(PageRequest.of(0, clamp(limit)));
    }

    @GetMapping("/decisions")
    public List<TradeDecision> decisions(@RequestParam(defaultValue = "200") int limit,
                                         @RequestParam(required = false) String symbol) {
        if (symbol != null && !symbol.isBlank()) {
            return decisionRepository.findBySymbolOrderByCreatedAtDesc(symbol.toUpperCase(), PageRequest.of(0, clamp(limit)));
        }
        return decisionRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, clamp(limit)));
    }

    @GetMapping("/candidates")
    public List<Candidate> candidates() {
        return candidateRepository.findAllByOrderByLastScoutedAtDesc();
    }

    @GetMapping("/lessons")
    public List<Lesson> lessons() {
        return lessonRepository.findAllByOrderByCreatedAtDesc();
    }

    @GetMapping("/memos")
    public List<FundMemo> memos(@RequestParam(required = false) String kind,
                                @RequestParam(defaultValue = "50") int limit) {
        if (kind != null && !kind.isBlank()) {
            return memoRepository.findByKindOrderByCreatedAtDesc(kind.toUpperCase(), PageRequest.of(0, clamp(limit)));
        }
        return memoRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, clamp(limit)));
    }

    @GetMapping("/events")
    public List<FundEvent> events(@RequestParam(defaultValue = "200") int limit) {
        return eventRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, clamp(limit)));
    }

    // ------------------------------------------------------------------ cycles

    @GetMapping("/cycles")
    public List<FundCycle> cycles(@RequestParam(defaultValue = "100") int limit,
                                  @RequestParam(defaultValue = "false") boolean includeRiskChecks) {
        if (includeRiskChecks) {
            return cycleRepository.findAllByOrderByStartedAtDesc(PageRequest.of(0, clamp(limit)));
        }
        return cycleRepository.findByTypeNotOrderByStartedAtDesc(CycleType.RISK_CHECK, PageRequest.of(0, clamp(limit)));
    }

    /** Agent call without the (large) prompts — the detail endpoint returns them. */
    public record AgentCallSummary(UUID id, String agent, String symbol, String provider, String model,
                                   boolean success, String error, int promptTokens, int completionTokens,
                                   BigDecimal costUsd, long latencyMs, Instant createdAt) {
        static AgentCallSummary of(AgentCall c) {
            return new AgentCallSummary(c.getId(), c.getAgent(), c.getSymbol(), c.getProvider(), c.getModel(),
                    c.isSuccess(), c.getError(), c.getPromptTokens(), c.getCompletionTokens(), c.getCostUsd(),
                    c.getLatencyMs(), c.getCreatedAt());
        }
    }

    public record CycleDetail(FundCycle cycle, List<AgentCallSummary> agentCalls, List<?> reports,
                              List<TradeDecision> decisions, List<Trade> trades, List<FundMemo> memos,
                              List<FundEvent> events) {
    }

    @GetMapping("/cycles/{id}")
    public ResponseEntity<CycleDetail> cycle(@PathVariable UUID id) {
        return cycleRepository.findById(id).map(c -> ResponseEntity.ok(new CycleDetail(c,
                callRepository.findByCycleIdOrderByCreatedAtAsc(id).stream().map(AgentCallSummary::of).toList(),
                reportRepository.findByCycleIdOrderByCreatedAtAsc(id),
                decisionRepository.findByCycleIdOrderByCreatedAtAsc(id),
                tradeRepository.findByCycleIdOrderByExecutedAtAsc(id),
                memoRepository.findByCycleId(id),
                eventRepository.findByCycleIdOrderByCreatedAtAsc(id))))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/agent-calls/{id}")
    public ResponseEntity<AgentCall> agentCall(@PathVariable UUID id) {
        return callRepository.findById(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    // ------------------------------------------------------------------ config

    @GetMapping("/config")
    public Map<String, Object> config() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("startingCash", props.getStartingCash());
        m.put("benchmark", props.getBenchmark());
        m.put("timezone", props.getTimezone());
        m.put("scheduler", props.getScheduler());
        m.put("execution", props.getExecution());
        m.put("risk", props.getRisk());
        m.put("scout", props.getScout());
        m.put("analysis", props.getAnalysis());
        m.put("marketProvider", marketProperties.getProvider());
        List<String> screens = new ArrayList<>();
        marketProperties.getTradingview().getScreens().forEach(s -> screens.add(s.getName() + " (sorted by "
                + s.getSortBy() + "): " + s.getFilters().stream()
                .map(f -> f.getLeft() + " " + f.getOperation() + " " + f.getRight()).toList()));
        m.put("tradingviewScreens", screens);
        m.put("minimumOrderUsd", com.trading.fund.engine.RiskRules.minimumOrder(props.getExecution()));
        m.put("llmProvider", llm.provider());
        m.put("llmReasoningModel", llm.modelFor(LlmRequest.Tier.REASONING));
        m.put("llmFastModel", llm.modelFor(LlmRequest.Tier.FAST));
        return m;
    }

    // ------------------------------------------------------------------ operations

    /** Heartbeat for external schedulers (GitHub Actions cron). Starts whatever is due. */
    @PostMapping("/tick")
    public FundOrchestrator.TickResult tick(@RequestParam(defaultValue = "EXTERNAL") String source) {
        return orchestrator.tick(source.toUpperCase());
    }

    @PostMapping("/run")
    public FundOrchestrator.TickResult run(@RequestParam CycleType type,
                                           @RequestParam(defaultValue = "false") boolean forceScout,
                                           @RequestParam(defaultValue = "false") boolean wait) {
        return orchestrator.runNow(type, forceScout, wait);
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, Object>> reset(@RequestParam String confirm,
                                                     @RequestParam(required = false) BigDecimal startingCash) {
        if (!"RESET".equals(confirm)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Pass confirm=RESET to wipe the fund"));
        }
        if (orchestrator.isBusy()) {
            return ResponseEntity.status(409).body(Map.of("message", "A cycle is running; try again when it finishes"));
        }
        BigDecimal cash = startingCash == null ? props.getStartingCash() : startingCash;
        if (cash.signum() <= 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "startingCash must be positive"));
        }
        ledger.reset(cash);
        return ResponseEntity.ok(Map.of("message", "Fund reset", "startingCash", cash));
    }

    private static int clamp(int limit) {
        return Math.max(1, Math.min(1000, limit));
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
