package com.example.ledger.chat;

import com.example.ledger.forecast.ForecastContracts.DailyForecast;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** Descriptive summaries of predicted days only, not historical facts or calibrated confidence. */
public record ForecastPatternEvidence(
    LocalDate start, LocalDate endInclusive, int predictedDays, long remainingPredictedExpense,
    List<Week> weeks, DayTypeComparison dayTypes, WindowComparison firstAndLastSevenDays
) {
    public record Week(LocalDate start, LocalDate endInclusive, int days, boolean fullWeek,
                       long predictedExpense, double dailyAverage) {}
    public record DayTypeComparison(int weekdayDays, int weekendDays, Double weekdayDailyAverage,
                                    Double weekendDailyAverage, Double weekendToWeekdayRatio,
                                    Double weekendSharePercent, String comparison) {}
    public record WindowComparison(LocalDate firstStart, LocalDate firstEndInclusive,
                                    LocalDate lastStart, LocalDate lastEndInclusive,
                                    long firstSevenDaysExpense, long lastSevenDaysExpense,
                                    Double changePercent) {}

    public static ForecastPatternEvidence from(List<DailyForecast> input) {
        var days = input.stream().sorted(Comparator.comparing(DailyForecast::date)).toList();
        if (days.isEmpty()) return null;
        for (int i=0; i<days.size(); i++) {
            if (days.get(i).predictedExpense()<0 || (i>0 && !days.get(i).date().equals(days.get(i-1).date().plusDays(1))))
                throw new IllegalArgumentException("Expected consecutive nonnegative forecast days");
        }
        var grouped = new TreeMap<LocalDate,List<DailyForecast>>();
        for (var day : days) grouped.computeIfAbsent(day.date().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
            ignored -> new ArrayList<>()).add(day);
        var weeks = grouped.values().stream().map(week -> new Week(week.getFirst().date(),week.getLast().date(),
            week.size(),week.size()==7,total(week),total(week)/(double)week.size())).toList();
        var weekend = days.stream().filter(day -> day.date().getDayOfWeek().getValue()>=6).toList();
        var weekday = days.stream().filter(day -> day.date().getDayOfWeek().getValue()<6).toList();
        long total = total(days);
        Double weekdayMean = weekday.isEmpty()?null:total(weekday)/(double)weekday.size();
        Double weekendMean = weekend.isEmpty()?null:total(weekend)/(double)weekend.size();
        // Require at least two days of each type; totals alone confound differing day counts.
        Double ratio = weekday.size()<2 || weekend.size()<2 || weekdayMean==0 ? null : weekendMean/weekdayMean;
        var types = new DayTypeComparison(weekday.size(),weekend.size(),weekdayMean,weekendMean,ratio,
            total==0?null:100.0*total(weekend)/total,
            ratio==null?"INSUFFICIENT_COMPARISON":ratio>1.2?"WEEKEND_HIGHER":ratio<1/1.2?"WEEKDAY_HIGHER":"SIMILAR");
        WindowComparison windows = null;
        if(days.size()>=14) {
            var first=days.subList(0,7); var last=days.subList(days.size()-7,days.size());
            long a=total(first), b=total(last);
            windows=new WindowComparison(first.getFirst().date(),first.getLast().date(),last.getFirst().date(),
                last.getLast().date(),a,b,a==0?null:100.0*(b-a)/a);
        }
        return new ForecastPatternEvidence(days.getFirst().date(),days.getLast().date(),days.size(),total,weeks,types,windows);
    }
    private static long total(List<DailyForecast> days) {
        return days.stream().mapToLong(DailyForecast::predictedExpense).sum();
    }
}
