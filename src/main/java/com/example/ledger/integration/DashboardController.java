package com.example.ledger.integration;

import com.example.ledger.ledger.LedgerService;
import com.example.ledger.forecast.StoredForecasts;
import java.time.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class DashboardController {
    private final LedgerService ledgers;
    private final StoredForecasts forecasts;
    public DashboardController(LedgerService ledgers,StoredForecasts forecasts) { this.ledgers=ledgers; this.forecasts=forecasts; }
    public record Dashboard(String month,long totalIncome,long totalExpense,long balance,
        String balanceDefinition,Long predictedMonthEndExpense,StoredForecasts.MonthResult forecast) {}
    @GetMapping("/api/dashboard") public Dashboard get(@RequestParam String month) {
        var m=YearMonth.parse(month);
        var actual=ledgers.summary(m.toString());
        var forecast=forecasts.month(m);
        return new Dashboard(m.toString(),actual.income(),actual.expense(),actual.balance(),"MONTH_INCOME_MINUS_EXPENSE",
            forecast.estimatedTotal(),forecast);
    }
}
