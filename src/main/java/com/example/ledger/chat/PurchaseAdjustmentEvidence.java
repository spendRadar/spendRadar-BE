package com.example.ledger.chat;

import com.example.ledger.common.LedgerTypes.Category;
import com.example.ledger.forecast.ForecastContracts;
import java.time.LocalDate;
import java.util.*;

/** A spending adjustment is a conditional scenario, never an automatic budget transfer. */
public record PurchaseAdjustmentEvidence(String basis,Category purchaseCategory,long referenceAmount,
    long beforePurchase,long purchasePrice,long afterPurchase,long requiredSavings,
    Category adjustmentCategory,Long remainingAdjustmentForecast,Long remainingAfterAdjustment,
    String assessment,String purchaseCategoryName,String adjustmentCategoryName,boolean lowPurchaseEstimate,List<SpendingEvidenceService.Merchant> recordedExamples) {
    public static PurchaseAdjustmentEvidence calculate(ChatContracts.Analysis analysis,ForecastContracts.Response forecast,
                                                        SpendingEvidenceService.Evidence spending,LocalDate today) {
        var target=forecast.categories().stream().filter(c->c.category()==analysis.categories().getFirst()).findFirst().orElseThrow();
        long reference=analysis.budget()!=null?analysis.budget():target.estimatedTotal();
        long after=Math.addExact(target.estimatedTotal(),analysis.purchasePrice());
        long needed=Math.max(0,after-reference);
        var offset=analysis.adjustmentCategory();
        if(offset==null) offset=forecast.categories().stream().filter(c->c.category()!=target.category()
            && Set.of(Category.FOOD,Category.LEISURE,Category.SHOPPING).contains(c.category()))
            .max(Comparator.comparingLong(c->remainingForecast(c,today)))
            .map(ForecastContracts.CategoryForecast::category).orElse(null);
        final Category chosen=offset;
        var source=forecast.categories().stream().filter(c->c.category()==chosen).findFirst().orElse(null);
        Long remaining=source==null?null:remainingForecast(source,today);
        String assessment=needed==0?"NO_ADJUSTMENT_NEEDED":chosen==target.category()?"SAME_CATEGORY":remaining==null?
            "NO_COMPARISON":remaining<needed?"EXCEEDS_REMAINING_FORECAST":"CONDITIONAL_ONLY";
        boolean low=target.previousThreeMonthAverage()!=null && target.previousThreeMonthAverage()>0
            && target.estimatedTotal()<target.previousThreeMonthAverage()*0.5;
        var examples=spending==null?List.<SpendingEvidenceService.Merchant>of():spending.categories().stream()
            .filter(c->c.category()==chosen).flatMap(c->c.merchants().stream()).limit(3).toList();
        return new PurchaseAdjustmentEvidence(analysis.budget()!=null?"BUDGET":"FORECAST_REFERENCE",target.category(),reference,
            target.estimatedTotal(),analysis.purchasePrice(),after,needed,chosen,remaining,
            remaining==null?null:remaining-needed,assessment,SpendingEvidenceService.label(target.category()),
            chosen==null?null:SpendingEvidenceService.label(chosen),low,examples);
    }
    private static long remainingForecast(ForecastContracts.CategoryForecast category,LocalDate today) {
        return category.dailyForecast().stream().filter(day->!day.date().isBefore(today))
            .mapToLong(ForecastContracts.DailyForecast::predictedExpense).sum();
    }
}
