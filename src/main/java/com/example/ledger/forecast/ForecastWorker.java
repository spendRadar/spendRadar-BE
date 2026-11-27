package com.example.ledger.forecast;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name="app.forecast.worker-enabled",havingValue="true",matchIfMissing=true)
public class ForecastWorker {
    private static final Logger log=LoggerFactory.getLogger(ForecastWorker.class);
    private final StoredForecasts forecasts;
    private volatile boolean ready;
    public ForecastWorker(StoredForecasts forecasts) { this.forecasts=forecasts; }
    @EventListener(ApplicationReadyEvent.class) public void ready() { forecasts.recoverInterrupted(); ready=true; }
    @Scheduled(fixedDelayString="${app.forecast.poll-ms:3000}",initialDelay=3000)
    public void tick() {
        if (!ready) return;
        try { forecasts.process(); } catch(RuntimeException e) { log.warn("Forecast worker failed ({})",e.getClass().getSimpleName()); }
    }
}
