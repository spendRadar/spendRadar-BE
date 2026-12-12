package com.example.ledger.forecast;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.ledger.advice.AdviceUnavailable;
import com.example.ledger.ai.AiSettings;
import com.example.ledger.common.LedgerTypes.Category;
import com.example.ledger.ledger.LedgerContracts.CategoryDailyExpense;
import com.example.ledger.ledger.LedgerService;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ForecastServiceTest {
    private final LedgerService ledgers = mock(LedgerService.class);
    private final TimesFmClient timesfm = mock(TimesFmClient.class);
    private final LocalDate start = LocalDate.of(2025, 1, 1);
    private final LocalDate monthStart = LocalDate.of(2026, 12, 1);
    private ForecastService service;

    private ForecastService serviceOn(LocalDate date) {
        var zone = ZoneId.of("Asia/Seoul");
        return new ForecastService(ledgers, timesfm,
            Clock.fixed(date.atStartOfDay(zone).toInstant(), zone),
            new AiSettings("", "", "", "", "", 120, 90));
    }

    @BeforeEach
    void setup() {
        service = serviceOn(LocalDate.of(2026, 12, 2));
        when(ledgers.categoryDailyExpenses(eq(start), any(), eq(List.of(Category.FOOD)))).thenAnswer(call -> {
            LocalDate end = call.getArgument(1);
            return start.datesUntil(end).map(date -> new CategoryDailyExpense(date, Category.FOOD, 100, 1)).toList();
        });
        when(timesfm.forecast(anyList(), any(), anyInt())).thenAnswer(call -> {
            LocalDate first = call.getArgument(1);
            int days = call.getArgument(2);
            return new TimesFmClient.Result("test-only", first.datesUntil(first.plusDays(days))
                .map(date -> new TimesFmClient.Point("FOOD", date, 200)).toList());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-01", "2026-12-02", "2026-12-31"})
    void usesNovemberCloseForTheEntireDecemberEvenAtMonthEnd(String date) {
        var result = serviceOn(LocalDate.parse(date)).forecast(
            new ForecastContracts.Request("2026-12", start, true, List.of(Category.FOOD)));
        var food = result.categories().getFirst();
        assertEquals(0, food.actualExpense());
        assertEquals(31 * 200, food.predictedExpense());
        assertEquals(food.predictedExpense(), result.estimatedTotal());
        assertEquals(31, food.dailyForecast().size());
        assertEquals(monthStart, food.dailyForecast().getFirst().date());
        assertEquals(LocalDate.of(2026, 12, 31), food.dailyForecast().getLast().date());
        assertEquals(LocalDate.of(2026, 11, 30), result.actualThrough());
        assertEquals(9100 / 3.0, food.previousThreeMonthAverage());
        assertEquals(List.of(new ForecastContracts.HistoricalMonth("2025-12", 3100)), food.sameMonthHistory());
        verify(ledgers).categoryDailyExpenses(start, monthStart, List.of(Category.FOOD));
        verify(timesfm).forecast(argThat(series -> series.size() == 1
            && series.getFirst().history().size() == ChronoUnit.DAYS.between(start, monthStart)
            && series.getFirst().history().getLast().date().equals(LocalDate.of(2026, 11, 30))), eq(monthStart), eq(31));
    }

    @Test
    void doesNotPredictJanuaryBeforeDecemberCloses() {
        assertThrows(IllegalArgumentException.class, () -> service.forecast(
            new ForecastContracts.Request("2027-01", start, true, List.of(Category.FOOD))));
        verifyNoInteractions(ledgers, timesfm);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-01-01", "2027-01-02", "2027-02-15", "2028-02-29"})
    void advancesCutoffAtYearRolloverAndHandlesFebruary(String date) {
        var month = YearMonth.from(LocalDate.parse(date));
        var result = serviceOn(LocalDate.parse(date)).forecast(
            new ForecastContracts.Request(month.toString(), start, true, List.of(Category.FOOD)));
        assertEquals(month.atDay(1).minusDays(1), result.actualThrough());
        assertEquals(month.lengthOfMonth(), result.categories().getFirst().dailyForecast().size());
        verify(ledgers).categoryDailyExpenses(start, month.atDay(1), List.of(Category.FOOD));
        verify(timesfm).forecast(anyList(), eq(month.atDay(1)), eq(month.lengthOfMonth()));
    }

    @Test
    void requiresNinetyDaysBeforeMonthStartRatherThanBeforeToday() {
        var error = assertThrows(AdviceUnavailable.class, () -> service.forecast(
            new ForecastContracts.Request("2026-12", monthStart.minusDays(89), true, null)));
        assertEquals("INSUFFICIENT_HISTORY", error.code());
        verifyNoInteractions(ledgers, timesfm);
    }

    @Test
    void acceptsExactlyNinetyCompletedHistoryDays() {
        var historyStart = monthStart.minusDays(90);
        when(ledgers.categoryDailyExpenses(historyStart, monthStart, List.of(Category.FOOD))).thenReturn(
            historyStart.datesUntil(monthStart).map(date -> new CategoryDailyExpense(date, Category.FOOD, 100, 1)).toList());
        assertEquals(6200, service.forecast(
            new ForecastContracts.Request("2026-12", historyStart, true, List.of(Category.FOOD))).estimatedTotal());
    }

    @Test
    void requiresConfirmedHistoryAndEnoughContextBeforeReadingDb() {
        assertThrows(AdviceUnavailable.class, () -> service.forecast(
            new ForecastContracts.Request("2026-12", start, false, null)));
        assertThrows(AdviceUnavailable.class, () -> service.forecast(
            new ForecastContracts.Request("2026-12", monthStart.minusDays(10), true, null)));
        verifyNoInteractions(ledgers, timesfm);
    }

    @Test
    void doesNotLabelNoVariableHistoryAsAiPrediction() {
        when(ledgers.categoryDailyExpenses(start, monthStart, List.of(Category.FOOD))).thenReturn(List.of());
        var result = service.forecast(new ForecastContracts.Request("2026-12", start, true, List.of(Category.FOOD)));
        assertEquals("NO_EXPENSE_HISTORY", result.categories().getFirst().source());
        assertEquals(0, result.estimatedTotal());
        assertEquals("not-used", result.modelId());
        verifyNoInteractions(timesfm);
    }
}
