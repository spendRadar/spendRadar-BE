package com.example.ledger.chat;

import com.example.ledger.advice.*;
import com.example.ledger.ai.OpenAiClient;
import com.example.ledger.forecast.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class ChatService {
    private final OpenAiClient llm;
    private final ForecastService forecasts;
    private final AdviceService purchases;
    private final Clock clock;
    private final SpendingEvidenceService spendingService;

    public ChatService(OpenAiClient llm, ForecastService forecasts, AdviceService purchases, Clock clock, SpendingEvidenceService spendingService) {
        this.llm = llm;
        this.forecasts = forecasts;
        this.purchases = purchases;
        this.clock = clock;
        this.spendingService=spendingService;
    }

    public ChatContracts.Response chat(ChatContracts.Request request) {
        return chat(request,null,ignored -> {});
    }

    public ChatContracts.Response chat(ChatContracts.Request request, java.util.function.Consumer<String> delta,
                                        java.util.function.Consumer<String> progress) {
        return chat(request,null,delta,progress);
    }

    public ChatContracts.Response chat(ChatContracts.Request request, LocalDate confirmedThrough,
                                        java.util.function.Consumer<String> delta, java.util.function.Consumer<String> progress) {
        progress.accept("질문을 확인하고 있어요.");
        var analysis = llm.interpret(request, LocalDate.now(clock));
        if (analysis.intent() == ChatContracts.Intent.CLARIFY) {
            return clarify(analysis, analysis.clarificationQuestion() == null
                ? "어느 기간의 지출을 확인하고 싶으신가요?" : analysis.clarificationQuestion());
        }
        if (!Boolean.TRUE.equals(request.historyComplete()) || request.historyStart() == null) {
            return clarify(analysis, "거래 기록 시작일을 지정하고 그 이후의 기록에 누락이 없는지 확인해주세요.");
        }
        var today = LocalDate.now(clock);
        var requiredThrough = analysis.intent() == ChatContracts.Intent.PURCHASE_CHECK
            || analysis.intent() == ChatContracts.Intent.SPENDING_REVIEW
            ? today.minusDays(1) : today.withDayOfMonth(1).minusDays(1);
        if (confirmedThrough != null && confirmedThrough.isBefore(requiredThrough)) {
            return clarify(analysis, requiredThrough + "까지의 거래 기록에 누락이 없는지 확인해주세요.");
        }

        ForecastContracts.Response forecast = null;
        AdviceContracts.Response purchase = null;
        ChatContracts.BudgetComparison budget = null;
        SpendingEvidenceService.Evidence spending = null;
        PurchaseAdjustmentEvidence adjustment = null;
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("intent",analysis.intent());
        String fallback;
        if (analysis.intent() == ChatContracts.Intent.PURCHASE_CHECK) {
            if (analysis.purchasePrice() == null || analysis.purchasePrice() <= 0
                || analysis.availableBalance() == null) {
                return clarify(analysis, "구매 금액과 오늘까지의 거래를 반영한 현재 가용 잔액을 알려주세요.");
            }
            if (request.historyStart().isAfter(LocalDate.now(clock).minusDays(180))) {
                return clarify(analysis, "구매 상담에는 최근 180일의 누락 없는 거래 기록이 필요합니다.");
            }
            progress.accept("앞으로의 지출과 잔액을 계산하고 있어요.");
            purchase = purchases.advise(new AdviceContracts.Request(null,
                analysis.purchasePrice(), analysis.availableBalance()));
            evidence.put("purchase", Map.of(
                "start", purchase.start(), "endExclusive", purchase.end(),
                "minimumWithoutPurchase", purchase.minimumWithoutPurchase(),
                "minimumWithPurchase", purchase.minimumWithPurchase(),
                "projectedShortfall", purchase.projectedShortfall(), "assumptions", purchase.assumptions()));
            fallback = "구매 후 향후 30일 예상 최소 잔액은 " + purchase.minimumWithPurchase()
                + "원입니다. 예측 오차와 오늘 남은 거래는 반영하지 않았습니다.";
        } else {
            boolean categoryPurchase = analysis.intent() == ChatContracts.Intent.CATEGORY_PURCHASE_CHECK;
            if (categoryPurchase) {
                if (analysis.purchasePrice() == null || analysis.purchasePrice() <= 0)
                    return clarify(analysis, "구매하려는 상품의 가격을 알려주실래요?");
                if (analysis.categories() == null || analysis.categories().size() != 1
                    || analysis.categories().getFirst() == com.example.ledger.common.LedgerTypes.Category.INCOME)
                    return clarify(analysis, "이 상품을 어느 지출 카테고리에 넣어 비교할까요?");
                if (analysis.budget() == null && "BUDGET".equals(analysis.comparisonBasis()))
                    return clarify(analysis, "해당 월에 이 카테고리로 쓸 전체 예산은 얼마인가요? 상품 가격에 더해 예산을 알려주시면 구매 후 초과 여부를 비교해드릴게요.");
                if (analysis.budget() == null && analysis.comparisonBasis() == null) {
                    // A general purchase question compares spending scenarios; it does not invent a budget.
                    analysis = new ChatContracts.Analysis(analysis.intent(),analysis.month(),analysis.categories(),null,
                        analysis.purchasePrice(),analysis.availableBalance(),analysis.clarificationQuestion(),
                        "FORECAST",analysis.adjustmentCategory());
                }
            }
            if (analysis.month() == null) {
                return clarify(analysis, "이번 달의 어떤 지출을 확인할까요?");
            }
            try {
                var month = YearMonth.parse(analysis.month());
                var now = YearMonth.now(clock);
                if (!month.equals(now)) {
                    return clarify(analysis, "현재는 직전 월 말일까지의 기록으로 이번 달 지출을 예측해요. 다음 달 예측은 이번 달 기록이 마감된 뒤 다음 달 1일부터 가능해요.");
                }
            } catch (DateTimeException e) {
                return clarify(analysis, "예측할 달을 다시 알려주세요.");
            }
            if (analysis.intent() == ChatContracts.Intent.BUDGET_CHECK && analysis.budget() == null) {
                return clarify(analysis, "선택한 기간과 카테고리에 사용할 예산을 알려주세요.");
            }
            progress.accept(analysis.intent()==ChatContracts.Intent.SPENDING_REVIEW
                ? "실제 소비 내역을 확인하고 있어요." : "소비 기록으로 예상 지출을 계산하고 있어요.");
            var spendingEnd = confirmedThrough != null && confirmedThrough.isBefore(today.minusDays(1))
                ? confirmedThrough.plusDays(1) : today;
            spending=spendingService.summarize(YearMonth.parse(analysis.month()),categoryPurchase?null:analysis.categories(),
                request.historyStart(),spendingEnd);
            evidence.put("recordedSpending",spending);
            if(spending!=null) {
                var focus=spending.categories().stream().filter(c->c.increaseFromSamePeriod()!=null && c.increaseFromSamePeriod()>0)
                    .max(Comparator.comparingDouble(SpendingEvidenceService.CategorySpending::increaseFromSamePeriod));
                if(focus.isPresent()) evidence.put("reviewFocus",focus.get());
            }
            if(analysis.budget()!=null && spending!=null && !categoryPurchase) {
                long actual=spending.categories().stream().mapToLong(SpendingEvidenceService.CategorySpending::actualExpense).sum();
                evidence.put("actualBudgetCheck",Map.of("actualExpense",actual,"budget",analysis.budget(),
                    "alreadyExceeded",actual>analysis.budget(),"excess",Math.max(0,actual-analysis.budget())));
            }
            if(analysis.intent()==ChatContracts.Intent.SPENDING_REVIEW) {
                long actual=spending==null?0:spending.categories().stream().mapToLong(SpendingEvidenceService.CategorySpending::actualExpense).sum();
                if(analysis.budget()!=null) budget=new ChatContracts.BudgetComparison(analysis.budget(),actual,analysis.budget()-actual);
                fallback="어제까지 선택한 항목에 기록된 지출은 " + actual + "원이에요. "
                    + (analysis.budget()==null?"예산이 없어 예산 초과 여부는 판단할 수 없어요.":"예산과 실제 지출을 비교해 내역을 점검해주세요.");
            } else {
                // Purchase plans need both target and adjustment-category model outputs.
                forecast = forecasts.forecast(new ForecastContracts.Request(analysis.month(), request.historyStart(),
                    true, categoryPurchase ? null : analysis.categories()));
                // 실제 일별 모델 출력에서 기간·요일 패턴을 계산하여 LLM 설명 근거로 전달합니다.
                evidence.put("forecast", Map.of("month", forecast.month(), "actualThrough", forecast.actualThrough(),
                    "estimatedTotal", forecast.estimatedTotal(), "assumptions", forecast.assumptions(),
                    "categories", forecast.categories().stream().map(CategoryEvidence::from).toList()));
                fallback = forecast.month() + "에 선택한 항목의 지출은 " + forecast.estimatedTotal()
                    + "원 정도로 예상돼요. 남은 기간의 소비에 따라 달라질 수 있어요.";
                if (categoryPurchase) {
                    adjustment=PurchaseAdjustmentEvidence.calculate(analysis,forecast,spending,LocalDate.now(clock));
                    long afterPurchase=adjustment.afterPurchase();
                    if(analysis.budget()!=null) {
                        budget=new ChatContracts.BudgetComparison(analysis.budget(),afterPurchase,analysis.budget()-afterPurchase);
                        evidence.put("budget",budget);
                    }
                    evidence.put("purchaseAdjustment",adjustment);
                    fallback="이번 구매를 추가하면 해당 카테고리는 " + afterPurchase + "원 정도로 예상돼요. "
                        + (analysis.budget()!=null?"예산":"기존 AI 예상액") + " 대비 추가 조정이 필요한 금액은 " + adjustment.requiredSavings()
                        + "원이에요. 다른 소비는 그대로라는 가정이며 구매 가능 여부를 보장하지는 않아요.";
                } else if (analysis.intent() == ChatContracts.Intent.BUDGET_CHECK) {
                    budget = new ChatContracts.BudgetComparison(analysis.budget(), forecast.estimatedTotal(),
                        analysis.budget() - forecast.estimatedTotal());
                    evidence.put("budget", budget);
                    fallback += " 예산과 예상 지출의 차이는 " + budget.remaining() + "원이에요. 지출 내역에서 조정할 수 있는 항목부터 살펴보면 좋겠어요.";
                }
            }
        }
        var emitted = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            progress.accept("소비 조언을 작성하고 있어요.");
            String text = delta == null ? llm.explain(request.message(), evidence) : llm.explainStream(request.message(),evidence,part -> {
                if(!part.isEmpty()) emitted.set(true);
                delta.accept(part);
            });
            return new ChatContracts.Response("COMPLETED", text,
                "LLM", analysis, forecast, purchase, budget, List.of(), spending, adjustment);
        } catch (AdviceUnavailable e) {
            if(emitted.get()) throw e; // Never append a fallback to a partial answer.
            return new ChatContracts.Response("COMPLETED", fallback, "TEMPLATE", analysis,
                forecast, purchase, budget, List.of("LLM 설명 생성 실패: " + e.code()), spending, adjustment);
        }
    }

    private ChatContracts.Response clarify(ChatContracts.Analysis analysis, String question) {
        return new ChatContracts.Response("NEEDS_CLARIFICATION", question, "CLARIFICATION",
            analysis, null, null, null, List.of());
    }

    private record CategoryEvidence(
        String category, String categoryName, String source, long actualExpense, long predictedExpense,
        long estimatedTotal, Double previousThreeMonthAverage,
        Double changeFromAveragePercent, List<ForecastContracts.HistoricalMonth> sameMonthHistory,
        ForecastPatternEvidence forecastPattern
    ) {
        static CategoryEvidence from(ForecastContracts.CategoryForecast item) {
            return new CategoryEvidence(item.category().name(), SpendingEvidenceService.label(item.category()), item.source(), item.actualExpense(),
                item.predictedExpense(), item.estimatedTotal(),
                item.previousThreeMonthAverage(), item.changeFromAveragePercent(), item.sameMonthHistory(),
                "TIMESFM".equals(item.source()) ? ForecastPatternEvidence.from(item.dailyForecast()) : null);
        }
    }
}
