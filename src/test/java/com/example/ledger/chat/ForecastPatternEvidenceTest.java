package com.example.ledger.chat;

import static org.junit.jupiter.api.Assertions.*;
import com.example.ledger.forecast.ForecastContracts.DailyForecast;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ForecastPatternEvidenceTest {
    private List<DailyForecast> days(LocalDate start,int count) {
        return start.datesUntil(start.plusDays(count)).map(d -> new DailyForecast(d,
            d.getDayOfWeek().getValue()>=6?200:100)).toList();
    }
    @Test void comparesDailyRatesAndKeepsPartialWeekDates() {
        var result=ForecastPatternEvidence.from(days(LocalDate.of(2026,11,11),20));
        assertEquals(2600,result.remainingPredictedExpense());
        assertEquals(2.0,result.dayTypes().weekendToWeekdayRatio());
        assertEquals("WEEKEND_HIGHER",result.dayTypes().comparison());
        assertEquals(14,result.dayTypes().weekdayDays());
        assertEquals(6,result.dayTypes().weekendDays());
        assertEquals(5,result.weeks().getFirst().days());
        assertFalse(result.weeks().getFirst().fullWeek());
        assertEquals(LocalDate.of(2026,11,11),result.weeks().getFirst().start());
        assertEquals(1,result.weeks().getLast().days());
        assertEquals(0.0,result.firstAndLastSevenDays().changePercent());
        assertEquals(900,result.firstAndLastSevenDays().firstSevenDaysExpense());
    }
    @Test void comparesDisjointSevenDayWindowsWithSameWeekdayComposition() {
        var start=LocalDate.of(2026,11,11);
        var input=new ArrayList<>(days(start,14));
        for(int i=7;i<14;i++) input.set(i,new DailyForecast(input.get(i).date(),input.get(i).predictedExpense()*2));
        Collections.reverse(input);
        var result=ForecastPatternEvidence.from(input);
        assertEquals(100.0,result.firstAndLastSevenDays().changePercent());
        assertTrue(result.firstAndLastSevenDays().lastStart().isAfter(result.firstAndLastSevenDays().firstEndInclusive()));
    }
    @Test void avoidsRatiosForZeroAndMissingComparisonWindows() {
        var zero=days(LocalDate.of(2026,11,11),14).stream().map(d->new DailyForecast(d.date(),0)).toList();
        var result=ForecastPatternEvidence.from(zero);
        assertNull(result.dayTypes().weekendToWeekdayRatio());
        assertEquals("INSUFFICIENT_COMPARISON",result.dayTypes().comparison());
        assertNull(result.dayTypes().weekendSharePercent());
        assertNull(result.firstAndLastSevenDays().changePercent());
        var shortResult=ForecastPatternEvidence.from(days(LocalDate.of(2026,11,13),2));
        assertNull(shortResult.firstAndLastSevenDays());
        assertNull(shortResult.dayTypes().weekendToWeekdayRatio());
        assertNull(ForecastPatternEvidence.from(List.of()));
    }
    @Test void rejectsGapsAndDuplicateDates() {
        var d=LocalDate.of(2026,11,11);
        assertThrows(IllegalArgumentException.class,()->ForecastPatternEvidence.from(List.of(new DailyForecast(d,1),new DailyForecast(d.plusDays(2),1))));
        assertThrows(IllegalArgumentException.class,()->ForecastPatternEvidence.from(List.of(new DailyForecast(d,1),new DailyForecast(d,1))));
    }
    @Test void recognizesHigherWeekdaySpending() {
        var start=LocalDate.of(2026,11,11);
        var input=start.datesUntil(start.plusDays(20)).map(d->new DailyForecast(d,d.getDayOfWeek().getValue()<6?300:100)).toList();
        assertEquals("WEEKDAY_HIGHER",ForecastPatternEvidence.from(input).dayTypes().comparison());
    }
}
