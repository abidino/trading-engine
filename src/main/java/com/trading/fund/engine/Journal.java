package com.trading.fund.engine;

import com.trading.fund.domain.FundEvent;
import com.trading.fund.repo.FundEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Writes the non-LLM journal ({@code fund_event}). Each line commits on its own so the trail
 * survives even when the surrounding cycle fails.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Journal {

    private final FundEventRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void info(UUID cycleId, String type, String symbol, String message) {
        write(cycleId, "INFO", type, symbol, message);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void warn(UUID cycleId, String type, String symbol, String message) {
        write(cycleId, "WARN", type, symbol, message);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void error(UUID cycleId, String type, String symbol, String message) {
        write(cycleId, "ERROR", type, symbol, message);
    }

    private void write(UUID cycleId, String severity, String type, String symbol, String message) {
        String msg = message == null ? "" : message;
        switch (severity) {
            case "ERROR" -> log.error("[{}] {} {}", type, symbol == null ? "" : symbol, msg);
            case "WARN" -> log.warn("[{}] {} {}", type, symbol == null ? "" : symbol, msg);
            default -> log.info("[{}] {} {}", type, symbol == null ? "" : symbol, msg);
        }
        FundEvent e = new FundEvent();
        e.setCycleId(cycleId);
        e.setSeverity(severity);
        e.setEventType(type);
        e.setSymbol(symbol);
        e.setMessage(msg.length() > 4000 ? msg.substring(0, 4000) : msg);
        e.setCreatedAt(Instant.now());
        repository.save(e);
    }
}
