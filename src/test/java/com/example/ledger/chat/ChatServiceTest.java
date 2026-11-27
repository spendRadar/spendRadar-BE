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
    private final ChatService service = new ChatService(llm, forecast, purchase,
        Clock.fixed(Instant.parse("2026-10-14T00:00:00Z"), ZoneId.of("Asia/Seoul")));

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

    @Test void asksForCategoryBudgetWithoutInventingIt() {
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-10",
            List.of(com.example.ledger.common.LedgerTypes.Category.SHOPPING),null,150000L,null,null));
        var result=service.chat(new ChatContracts.Request("15만원 운동화 살까?",List.of(),LocalDate.of(2025,1,1),true));
        assertEquals("NEEDS_CLARIFICATION",result.status());
        assertTrue(result.answer().contains("예산"));
        verifyNoInteractions(forecast,purchase);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"300000,280000,-130000", "500000,280000,70000", "300000,150000,0", "300000,400000,-250000"})
    void addsPurchaseOnceAndComparesCategoryBudget(long limit,long baseline,long remaining) {
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(
            ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,"2026-10",
            List.of(com.example.ledger.common.LedgerTypes.Category.SHOPPING),limit,150000L,null,null));
        when(forecast.forecast(any())).thenAnswer(call -> {
            ForecastContracts.Request req=call.getArgument(0);
            assertEquals(List.of(com.example.ledger.common.LedgerTypes.Category.SHOPPING),req.categories());
            return new ForecastContracts.Response("2026-10",LocalDate.of(2026,10,13),LocalDate.of(2025,1,1),
                "test-only",baseline,List.of(),List.of());
        });
        when(llm.explain(anyString(),any())).thenAnswer(call -> {
            var tree=new tools.jackson.databind.json.JsonMapper().valueToTree(call.getArgument(1));
            var scenario=tree.path("categoryPurchase");
            assertEquals(baseline+150000,scenario.path("afterPurchase").asLong());
            assertEquals(Math.max(0,-remaining),scenario.path("excessAfterPurchase").asLong());
            assertEquals(baseline>limit,scenario.path("alreadyOverBudget").asBoolean());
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
