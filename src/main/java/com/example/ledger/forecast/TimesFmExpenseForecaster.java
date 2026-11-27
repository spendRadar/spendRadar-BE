package com.example.ledger.forecast;

import com.example.ledger.advice.ExpenseForecaster;
import com.example.ledger.ledger.LedgerContracts.DailyExpense;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/** 기존 구매 상담도 같은 Python 예측 서버를 사용합니다. */
@Component
public class TimesFmExpenseForecaster implements ExpenseForecaster {
    private final TimesFmClient timesfm;

    public TimesFmExpenseForecaster(TimesFmClient timesfm) {
        this.timesfm = timesfm;
    }

    @Override
    public void requireConfigured() {
        timesfm.requireConfigured();
    }

    @Override
    public Forecast forecast(List<DailyExpense> history, LocalDate start, int days) {
        var observations = history.stream()
            .map(day -> new TimesFmClient.Observation(day.date(), day.recordedExpense())).toList();
        var result = timesfm.forecast(List.of(new TimesFmClient.Series("EXPENSE_TOTAL", observations)), start, days);
        return new Forecast(result.modelId(), result.predictions().stream()
            .map(point -> new Prediction(point.date(), point.amount())).toList());
    }
}
