package com.example.ledger.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.example.ledger.common.LedgerTypes.Category;
import com.example.ledger.forecast.ForecastContracts;
import com.example.ledger.ledger.TransactionContracts;
import com.example.ledger.ledger.TransactionService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class SpendingEvidenceTest {
    private final TransactionService transactions=mock(TransactionService.class);
    private TransactionContracts.Transaction entry(long id,String name,LocalDate date,long amount,String type,String category) {
        return new TransactionContracts.Transaction(id,name,date,category,category,amount,type,null,null);
    }
    private TransactionContracts.Month month(int year,int month,List<TransactionContracts.Transaction> rows) {
        return new TransactionContracts.Month(year,month,List.of(new TransactionContracts.Day(LocalDate.of(year,month,1),new TransactionContracts.Totals(0,0),rows)));
    }
    @Test void usesActualExpensesAndSameElapsedDaysNotFullPriorMonths() {
        when(transactions.list(anyString())).thenReturn(List.of());
        when(transactions.list("2026-12")).thenReturn(List.of(month(2026,12,List.of(
            entry(1,"한솥",LocalDate.of(2026,12,1),-10000,"expense","FOOD"),
            entry(2,"한솥",LocalDate.of(2026,12,3),-20000,"expense","FOOD"),
            entry(3,"오늘 기록",LocalDate.of(2026,12,4),-50000,"expense","FOOD"),
            entry(4,"급여",LocalDate.of(2026,12,1),500000,"income","INCOME")))));
        for(int m=9;m<=11;m++) when(transactions.list(String.format("2026-%02d",m))).thenReturn(List.of(month(2026,m,List.of(
            entry(5,"이전 식사",LocalDate.of(2026,m,2),-12000,"expense","FOOD"),
            entry(6,"비교 제외",LocalDate.of(2026,m,20),-900000,"expense","FOOD")))));
        var result=new SpendingEvidenceService(transactions).summarize(YearMonth.of(2026,12),List.of(),LocalDate.of(2025,1,1),LocalDate.of(2026,12,4));
        assertEquals(1,result.categories().size());
        var food=result.categories().getFirst();
        assertEquals(30000,food.actualExpense());assertEquals(12000.0,food.previousThreeMonthSamePeriodAverage());
        assertEquals(18000.0,food.increaseFromSamePeriod());
        assertEquals(2,food.merchants().getFirst().count());assertEquals(15000,food.merchants().getFirst().averageTicket());
        assertEquals("한솥",food.largestEntries().getFirst().name());assertEquals(20000,food.largestEntries().getFirst().amount());
        var noHistory=new SpendingEvidenceService(transactions).summarize(YearMonth.of(2026,12),List.of(Category.FOOD),LocalDate.of(2026,10,1),LocalDate.of(2026,12,4));
        assertNull(noHistory.categories().getFirst().increaseFromSamePeriod());
    }
    private ForecastContracts.CategoryForecast forecast(Category category,long actual,long remaining,Double average) {
        return new ForecastContracts.CategoryForecast(category,"TIMESFM",actual,remaining,actual+remaining,average,null,List.of(),
            List.of(new ForecastContracts.DailyForecast(LocalDate.of(2026,12,3),actual),
                new ForecastContracts.DailyForecast(LocalDate.of(2026,12,4),remaining)));
    }
    private ForecastContracts.Response forecast(long remaining) {
        return new ForecastContracts.Response("2026-12",LocalDate.of(2026,12,3),LocalDate.of(2025,1,1),"test",999999,
            List.of(forecast(Category.SHOPPING,100000,50000,400000.0),forecast(Category.FOOD,200000,remaining,400000.0)),List.of());
    }
    @Test void offsetsOnlyFutureSpendingAndKeepsForecastReferenceDistinctFromBudget() {
        var analysis=new ChatContracts.Analysis(ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-12",List.of(Category.SHOPPING),300000L,200000L,null,null,"BUDGET",Category.FOOD);
        var result=PurchaseAdjustmentEvidence.calculate(analysis,forecast(100000),null,LocalDate.of(2026,12,4));
        assertEquals(150000,result.beforePurchase());assertEquals(350000,result.afterPurchase());
        assertEquals(50000,result.requiredSavings());assertEquals(50000,result.remainingAfterAdjustment());
        assertEquals("CONDITIONAL_ONLY",result.assessment());assertTrue(result.lowPurchaseEstimate());
        var tooMuch=PurchaseAdjustmentEvidence.calculate(analysis,forecast(30000),null,LocalDate.of(2026,12,4));
        assertEquals("EXCEEDS_REMAINING_FORECAST",tooMuch.assessment());
        var modelReference=new ChatContracts.Analysis(analysis.intent(),analysis.month(),analysis.categories(),null,200000L,null,null,"FORECAST",Category.FOOD);
        var withoutBudget=PurchaseAdjustmentEvidence.calculate(modelReference,forecast(100000),null,LocalDate.of(2026,12,4));
        assertEquals("FORECAST_REFERENCE",withoutBudget.basis());assertEquals(200000,withoutBudget.requiredSavings());
        assertEquals("EXCEEDS_REMAINING_FORECAST",withoutBudget.assessment());
    }
    @Test void needsNoTransferWhenWithinBudgetAndNeverUsesSameCategoryAsCrossCategory() {
        var analysis=new ChatContracts.Analysis(ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-12",List.of(Category.SHOPPING),500000L,200000L,null,null,"BUDGET",Category.FOOD);
        assertEquals("NO_ADJUSTMENT_NEEDED",PurchaseAdjustmentEvidence.calculate(analysis,forecast(100000),null,LocalDate.of(2026,12,4)).assessment());
        var same=new ChatContracts.Analysis(analysis.intent(),analysis.month(),analysis.categories(),300000L,200000L,null,null,"BUDGET",Category.SHOPPING);
        assertEquals("SAME_CATEGORY",PurchaseAdjustmentEvidence.calculate(same,forecast(100000),null,LocalDate.of(2026,12,4)).assessment());
    }

    @Test void monthlyForecastDoesNotCountElapsedDaysAsFutureSavings() {
        var analysis=new ChatContracts.Analysis(ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-12",List.of(Category.SHOPPING),
            null,50000L,null,null,"FORECAST",Category.FOOD);
        var response=new ForecastContracts.Response("2026-12",LocalDate.of(2026,11,30),LocalDate.of(2025,1,1),"test",230000,
            List.of(new ForecastContracts.CategoryForecast(Category.SHOPPING,"TIMESFM",0,100000,100000,null,null,List.of(),List.of()),
                new ForecastContracts.CategoryForecast(Category.FOOD,"TIMESFM",0,130000,130000,null,null,List.of(),List.of(
                    new ForecastContracts.DailyForecast(LocalDate.of(2026,12,1),100000),
                    new ForecastContracts.DailyForecast(LocalDate.of(2026,12,2),30000)))),List.of());
        var result=PurchaseAdjustmentEvidence.calculate(analysis,response,null,LocalDate.of(2026,12,2));
        assertEquals(30000,result.remainingAdjustmentForecast());
        assertEquals("EXCEEDS_REMAINING_FORECAST",result.assessment());
    }
}
