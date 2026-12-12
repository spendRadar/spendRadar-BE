package com.example.ledger.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.ledger.advice.*;
import com.example.ledger.ai.OpenAiClient;
import com.example.ledger.forecast.*;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatServiceTest {
    private final OpenAiClient llm = mock(OpenAiClient.class);
    private final ForecastService forecast = mock(ForecastService.class);
    private final AdviceService purchase = mock(AdviceService.class);
    private final SpendingEvidenceService spending = mock(SpendingEvidenceService.class);
    private final ChatService service = new ChatService(llm, forecast, purchase,
        Clock.fixed(Instant.parse("2026-10-14T00:00:00Z"), ZoneId.of("Asia/Seoul")), spending);

    @Test void reviewsRecordedOverspendingWithoutForecastingOrReaddingPurchases() {
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.SPENDING_REVIEW,"2026-10",List.of(),60000L,null,null,null));
        var food=new SpendingEvidenceService.CategorySpending(
            com.example.ledger.common.LedgerTypes.Category.FOOD,"식비",67400,3,68000.0,-600.0,
            List.of(new SpendingEvidenceService.Merchant("한솥",30000,2,15000)),List.of());
        when(spending.summarize(any(),any(),any(),any())).thenReturn(new SpendingEvidenceService.Evidence(
            "2026-10",LocalDate.of(2026,10,13),true,List.of(food)));
        when(llm.explain(anyString(),any())).thenAnswer(call -> {
            var tree=new tools.jackson.databind.json.JsonMapper().valueToTree(call.getArgument(1));
            assertFalse(tree.has("forecast"));
            assertEquals(7400,tree.path("actualBudgetCheck").path("excess").asLong());
            assertEquals("한솥",tree.path("recordedSpending").path("categories").get(0).path("merchants").get(0).path("name").asString());
            return "실제 식비가 예산을 초과했어요.";
        });
        var result=service.chat(new ChatContracts.Request("이미 쓴 식비를 확인해줘",List.of(),LocalDate.of(2025,1,1),true));
        assertEquals(-7400,result.budget().remaining());
        assertNull(result.forecast());
        assertNotNull(result.spending());
        verifyNoInteractions(forecast,purchase);
    }

    @Test
    void asksForMissingPurchaseBalanceWithoutInvokingPrediction() {
        when(llm.interpret(any(), any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.PURCHASE_CHECK, null, List.of(), null, 100000L, null, null));
        var result = service.chat(new ChatContracts.Request("사도 돼?", List.of(), LocalDate.of(2025, 1, 1), true));
        assertEquals("NEEDS_CLARIFICATION", result.status());
        verifyNoInteractions(forecast, purchase);
    }

    @Test
    void computesBudgetOnServerAndRetainsEvidenceWhenExplanationFails() {
        when(llm.interpret(any(), any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.BUDGET_CHECK, "2026-10", List.of(), 300000L, null, null, null));
        when(forecast.forecast(any())).thenReturn(new ForecastContracts.Response(
            "2026-10", LocalDate.of(2026, 10, 13), LocalDate.of(2025, 1, 1), "test-only", 350000,
            List.of(), List.of()));
        when(llm.explain(anyString(), any())).thenThrow(new AdviceUnavailable(502, "OPENAI_UNAVAILABLE", "test"));
        var result = service.chat(new ChatContracts.Request("30만원 예산", List.of(), LocalDate.of(2025, 1, 1), true));
        assertEquals(-50000, result.budget().remaining());
        assertEquals("TEMPLATE", result.explanationSource());
        assertEquals("COMPLETED", result.status());
        assertNotNull(result.forecast());
        assertFalse(result.warnings().isEmpty());
    }
    @Test
    void passesActualDailyPredictionPatternsToLlm() {
        when(llm.interpret(any(), any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.FORECAST_EXPENSES, "2026-10", List.of(), null, null, null, null));
        var start=LocalDate.of(2026,10,14);
        var daily=start.datesUntil(start.plusDays(14)).map(d->new ForecastContracts.DailyForecast(d,100)).toList();
        var category=new ForecastContracts.CategoryForecast(com.example.ledger.common.LedgerTypes.Category.FOOD,
            "TIMESFM",500,1400,1900,900.0,111.0,List.of(),daily);
        when(forecast.forecast(any())).thenReturn(new ForecastContracts.Response(
            "2026-10",start.minusDays(1),LocalDate.of(2025,1,1),"google/timesfm-2.5-200m-pytorch",
            1900,List.of(category),List.of()));
        when(llm.explain(anyString(),any())).thenAnswer(call -> {
            var tree=new tools.jackson.databind.json.JsonMapper().valueToTree(call.getArgument(1));
            var pattern=tree.path("forecast").path("categories").get(0).path("forecastPattern");
            assertEquals(1400,pattern.path("remainingPredictedExpense").asLong());
            assertEquals(1.0,pattern.path("dayTypes").path("weekendToWeekdayRatio").asDouble());
            assertEquals(700,pattern.path("firstAndLastSevenDays").path("lastSevenDaysExpense").asLong());
            return "실제 일별 예측을 바탕으로 설명해요.";
        });
        var result=service.chat(new ChatContracts.Request("남은 기간 소비 조언",List.of(),LocalDate.of(2025,1,1),true));
        assertEquals("LLM",result.explanationSource());
        verify(llm).explain(anyString(),any());
    }

    @Test void asksForExplicitlyRequestedCategoryBudgetWithoutInventingIt() {
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-10",
            List.of(com.example.ledger.common.LedgerTypes.Category.SHOPPING),null,150000L,null,null,"BUDGET",null));
        var result=service.chat(new ChatContracts.Request("쇼핑 예산 안에서 15만원 운동화 살까?",List.of(),LocalDate.of(2025,1,1),true));
        assertEquals("NEEDS_CLARIFICATION",result.status());
        assertTrue(result.answer().contains("예산"));
        verifyNoInteractions(forecast,purchase);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(strings={"FORECAST"})
    void shortPurchaseQuestionUsesForecastWithoutInventingBudgetOrBalance(String basis) {
        var shopping=com.example.ledger.common.LedgerTypes.Category.SHOPPING;
        var food=com.example.ledger.common.LedgerTypes.Category.FOOD;
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-10",List.of(shopping),null,350000L,null,null,basis,null));
        when(forecast.forecast(any())).thenReturn(new ForecastContracts.Response(
            "2026-10",LocalDate.of(2026,10,13),LocalDate.of(2025,1,1),"test-only",600000,
            List.of(new ForecastContracts.CategoryForecast(shopping,"TIMESFM",0,100000,100000,null,null,List.of(),List.of()),
                new ForecastContracts.CategoryForecast(food,"TIMESFM",0,500000,500000,null,null,List.of(),
                    List.of(new ForecastContracts.DailyForecast(LocalDate.of(2026,10,14),500000)))),List.of()));
        when(llm.explain(anyString(),any())).thenReturn("기존 소비 예측과 추가 구매를 비교했어요.");
        var result=service.chat(new ChatContracts.Request("이번 달에 35만원 운동화 사도 될까?",List.of(),LocalDate.of(2025,1,1),true));
        assertEquals("COMPLETED",result.status());
        assertEquals("FORECAST",result.interpretation().comparisonBasis());
        assertNull(result.budget());
        assertNull(result.interpretation().availableBalance());
        assertEquals(450000,result.adjustment().afterPurchase());
        assertEquals(350000,result.adjustment().requiredSavings());
        assertEquals("FORECAST_REFERENCE",result.adjustment().basis());
        assertEquals(food,result.adjustment().adjustmentCategory());
        assertEquals("CONDITIONAL_ONLY",result.adjustment().assessment());
        verifyNoInteractions(purchase);
    }

    @Test void nextMonthForecastWaitsForMonthCloseWithoutCallingModel() {
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.FORECAST_EXPENSES,"2026-11",List.of(),null,null,null,null));
        var result=service.chat(new ChatContracts.Request("다음 달 지출 예상",List.of(),LocalDate.of(2025,1,1),true));
        assertEquals("NEEDS_CLARIFICATION",result.status());
        assertTrue(result.answer().contains("마감"));
        verifyNoInteractions(forecast,purchase,spending);
    }

    @Test void monthEndConfirmationAllowsForecastButNotUnconfirmedSpendingReview() {
        var through=LocalDate.of(2026,9,30);
        var request=new ChatContracts.Request("이번 달 예상",List.of(),LocalDate.of(2025,1,1),true);
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.FORECAST_EXPENSES,"2026-10",List.of(),null,null,null,null));
        when(forecast.forecast(any())).thenReturn(new ForecastContracts.Response("2026-10",through,request.historyStart(),
            "test",10000,List.of(),List.of()));
        when(llm.explain(anyString(),any())).thenReturn("전월 마감 기준 예상이에요.");
        assertEquals("COMPLETED",service.chat(request,through,null,ignored -> {}).status());
        verify(spending).summarize(YearMonth.of(2026,10),List.of(),request.historyStart(),LocalDate.of(2026,10,1));
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.SPENDING_REVIEW,"2026-10",List.of(),null,null,null,null));
        assertEquals("NEEDS_CLARIFICATION",service.chat(request,through,null,ignored -> {}).status());
        verify(forecast,times(1)).forecast(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"300000,280000,-130000", "500000,280000,70000", "300000,150000,0", "300000,400000,-250000"})
    void addsPurchaseOnceAndComparesCategoryBudget(long limit,long baseline,long remaining) {
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-10",
            List.of(com.example.ledger.common.LedgerTypes.Category.SHOPPING),limit,150000L,null,null));
        when(forecast.forecast(any())).thenAnswer(call -> {
            ForecastContracts.Request req=call.getArgument(0);
            assertNull(req.categories());
            return new ForecastContracts.Response("2026-10",LocalDate.of(2026,10,13),LocalDate.of(2025,1,1),
                "test-only",baseline,List.of(new ForecastContracts.CategoryForecast(
                    com.example.ledger.common.LedgerTypes.Category.SHOPPING,"TIMESFM",0,baseline,baseline,null,null,List.of(),List.of())),List.of());
        });
        when(llm.explain(anyString(),any())).thenAnswer(call -> {
            var tree=new tools.jackson.databind.json.JsonMapper().valueToTree(call.getArgument(1));
            var scenario=tree.path("purchaseAdjustment");
            assertEquals(baseline+150000,scenario.path("afterPurchase").asLong());
            assertEquals(Math.max(0,-remaining),scenario.path("requiredSavings").asLong());

            return "구매 후 예산을 비교했어요.";
        });
        var result=service.chat(new ChatContracts.Request("운동화 사도 될까?",List.of(),LocalDate.of(2025,1,1),true));
        assertEquals("COMPLETED",result.status());
        assertEquals(remaining,result.budget().remaining());
        assertEquals(baseline,result.forecast().estimatedTotal());
        assertEquals(baseline+150000,result.budget().estimatedExpense());
        assertNull(result.purchase());
        verifyNoInteractions(purchase);
    }
}
