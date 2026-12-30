package com.trading.fund.engine;

import com.trading.fund.domain.FundAccount;
import com.trading.fund.domain.FundPosition;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeReason;
import com.trading.fund.domain.TradeSide;
import com.trading.fund.repo.FundAccountRepository;
import com.trading.fund.repo.FundPositionRepository;
import com.trading.fund.repo.TradeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Simulated broker. Fills market orders at the last price moved against us by the configured
 * slippage, supports fractional shares, keeps cash, positions and the trade log consistent in one
 * transaction per fill. No commissions (US brokers are commission-free for stocks).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaperBroker {

    private static final int QTY_SCALE = 6;

    private final FundProperties properties;
    private final FundLedger ledger;
    private final FundAccountRepository accountRepository;
    private final FundPositionRepository positionRepository;
    private final TradeRepository tradeRepository;

    /** Parameters describing a new or added-to position. */
    public record BuyOrder(String symbol, BigDecimal notional, double lastPrice, BigDecimal stopLoss,
                           BigDecimal takeProfit, BigDecimal atr, String sector, String thesis,
                           UUID decisionId, UUID cycleId) {
    }

    @Transactional
    public Trade buy(BuyOrder order) {
        FundAccount account = ledger.account();
        BigDecimal commission = commission();
        BigDecimal notional = order.notional().min(account.getCash().subtract(commission)).setScale(2, RoundingMode.DOWN);
        if (notional.compareTo(properties.getExecution().getMinOrderUsd()) < 0) {
            throw new IllegalStateException("Order for " + order.symbol() + " below minimum after cash cap: " + notional);
        }
        BigDecimal fillPrice = BigDecimal.valueOf(order.lastPrice() * (1 + slippage())).setScale(6, RoundingMode.HALF_UP);
        BigDecimal quantity = notional.divide(fillPrice, QTY_SCALE, RoundingMode.DOWN);
        if (quantity.signum() <= 0) {
            throw new IllegalStateException("Zero quantity for " + order.symbol());
        }
        BigDecimal cost = quantity.multiply(fillPrice).setScale(4, RoundingMode.HALF_UP);
        BigDecimal slippageCost = quantity.multiply(fillPrice.subtract(BigDecimal.valueOf(order.lastPrice())))
                .setScale(4, RoundingMode.HALF_UP);

        Instant now = Instant.now();
        FundPosition p = positionRepository.findBySymbol(order.symbol()).orElse(null);
        if (p == null) {
            p = new FundPosition();
            p.setSymbol(order.symbol());
            p.setQuantity(quantity);
            // Cost basis includes the buy commission, so realized P/L is net of every fee.
            p.setAvgCost(cost.add(commission).divide(quantity, 6, RoundingMode.HALF_UP));
            p.setOpenedAt(now);
            p.setEntryDecisionId(order.decisionId());
            p.setThesis(order.thesis());
            p.setSector(order.sector());
            p.setAtr(order.atr());
        } else {
            BigDecimal newQty = p.getQuantity().add(quantity);
            BigDecimal newAvg = p.getQuantity().multiply(p.getAvgCost()).add(cost).add(commission)
                    .divide(newQty, 6, RoundingMode.HALF_UP);
            p.setQuantity(newQty);
            p.setAvgCost(newAvg);
            if (order.thesis() != null) {
                p.setThesis(order.thesis());
            }
            if (order.atr() != null) {
                p.setAtr(order.atr());
            }
        }
        if (order.stopLoss() != null) {
            p.setStopLoss(order.stopLoss());
        }
        if (order.takeProfit() != null) {
            p.setTakeProfit(order.takeProfit());
            p.setScaledOut(false);
        }
        p.setLastPrice(BigDecimal.valueOf(order.lastPrice()));
        p.setLastPriceAt(now);
        p.setUpdatedAt(now);
        positionRepository.save(p);

        account.setCash(account.getCash().subtract(cost).subtract(commission));
        account.setUpdatedAt(now);
        accountRepository.save(account);

        Trade t = new Trade();
        t.setSymbol(order.symbol());
        t.setSide(TradeSide.BUY);
        t.setQuantity(quantity);
        t.setPrice(fillPrice);
        t.setNotional(cost);
        t.setSlippageCost(slippageCost);
        t.setCommission(commission);
        t.setReason(TradeReason.STRATEGY);
        t.setDecisionId(order.decisionId());
        t.setCycleId(order.cycleId());
        t.setExecutedAt(now);
        log.info("BUY {} qty={} @{} cost={} commission={}", order.symbol(), quantity, fillPrice, cost, commission);
        return tradeRepository.save(t);
    }

    /**
     * Sells {@code fraction} (0..1] of the position. A fraction of 1 closes it.
     */
    @Transactional
    public Trade sell(String symbol, double fraction, double lastPrice, TradeReason reason,
                      UUID decisionId, UUID cycleId) {
        FundPosition p = positionRepository.findBySymbol(symbol)
                .orElseThrow(() -> new IllegalStateException("No position in " + symbol));
        double f = Math.max(0, Math.min(1, fraction));
        BigDecimal quantity = f >= 0.999 ? p.getQuantity()
                : p.getQuantity().multiply(BigDecimal.valueOf(f)).setScale(QTY_SCALE, RoundingMode.DOWN);
        if (quantity.signum() <= 0) {
            throw new IllegalStateException("Zero quantity to sell for " + symbol);
        }
        BigDecimal fillPrice = BigDecimal.valueOf(lastPrice * (1 - slippage())).setScale(6, RoundingMode.HALF_UP);
        BigDecimal proceeds = quantity.multiply(fillPrice).setScale(4, RoundingMode.HALF_UP);
        BigDecimal commission = commission();
        BigDecimal realized = proceeds.subtract(commission).subtract(quantity.multiply(p.getAvgCost()))
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal slippageCost = quantity.multiply(BigDecimal.valueOf(lastPrice).subtract(fillPrice))
                .setScale(4, RoundingMode.HALF_UP);

        Instant now = Instant.now();
        BigDecimal remaining = p.getQuantity().subtract(quantity);
        if (remaining.compareTo(new BigDecimal("0.000001")) < 0) {
            positionRepository.delete(p);
        } else {
            p.setQuantity(remaining);
            p.setLastPrice(BigDecimal.valueOf(lastPrice));
            p.setLastPriceAt(now);
            p.setUpdatedAt(now);
            positionRepository.save(p);
        }

        FundAccount account = ledger.account();
        account.setCash(account.getCash().add(proceeds).subtract(commission));
        account.setUpdatedAt(now);
        accountRepository.save(account);

        Trade t = new Trade();
        t.setSymbol(symbol);
        t.setSide(TradeSide.SELL);
        t.setQuantity(quantity);
        t.setPrice(fillPrice);
        t.setNotional(proceeds);
        t.setSlippageCost(slippageCost);
        t.setCommission(commission);
        t.setRealizedPnl(realized);
        t.setReason(reason);
        t.setDecisionId(decisionId);
        t.setCycleId(cycleId);
        t.setExecutedAt(now);
        log.info("SELL {} qty={} @{} proceeds={} pnl={} ({})", symbol, quantity, fillPrice, proceeds, realized, reason);
        return tradeRepository.save(t);
    }

    @Transactional
    public void updateStops(String symbol, BigDecimal stopLoss, BigDecimal takeProfit, Boolean scaledOut) {
        positionRepository.findBySymbol(symbol).ifPresent(p -> {
            if (stopLoss != null) {
                p.setStopLoss(stopLoss);
            }
            if (takeProfit != null) {
                p.setTakeProfit(takeProfit);
            }
            if (scaledOut != null) {
                p.setScaledOut(scaledOut);
            }
            p.setUpdatedAt(Instant.now());
            positionRepository.save(p);
        });
    }

    private BigDecimal commission() {
        BigDecimal c = properties.getExecution().getCommissionPerOrder();
        return c == null ? BigDecimal.ZERO : c;
    }

    private double slippage() {
        return properties.getExecution().getSlippageBps() / 10_000.0;
    }
}
