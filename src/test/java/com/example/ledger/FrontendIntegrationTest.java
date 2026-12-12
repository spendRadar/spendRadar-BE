package com.example.ledger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.ledger.advice.AdviceUnavailable;
import com.example.ledger.ai.OpenAiClient;
import com.example.ledger.chat.*;
import com.example.ledger.common.LedgerTypes.Category;
import com.example.ledger.forecast.*;
import com.example.ledger.integration.DataRevision;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=jdbc:h2:mem:frontend;DB_CLOSE_DELAY=-1", "spring.jpa.hibernate.ddl-auto=validate",
    "app.forecast.worker-enabled=false", "app.ai.openai-key=", "app.ai.timesfm-url="
})
class FrontendIntegrationTest {
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired StoredForecasts forecasts;
    @Autowired DataRevision revision;
    @Autowired Clock clock;
    @MockitoBean ForecastService model;
    @MockitoBean OpenAiClient llm;
    final HttpClient http=HttpClient.newHttpClient();
    final JsonMapper json=new JsonMapper();

    @BeforeEach void resetData() {
        db.update("DELETE FROM chat_message");
        db.update("DELETE FROM forecast_result");
        db.update("DELETE FROM ledger");
        revision.save(null,null); forecasts.recoverInterrupted();
    }
    HttpResponse<String> call(String method,String path,String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+path)).header("Content-Type","application/json")
            .method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    JsonNode body(HttpResponse<String> r,int status) {
        assertEquals(status,r.statusCode(),r.body()); return json.readTree(r.body());
    }
    String expense() { return """
        {"name":"점심","date":"2026-11-01","amount":12000,"categoryId":"food","type":"expense","paymentMethod":"테스트 카드"}
        """; }

    @Test void transactionLifecycleGroupingAndDashboard() throws Exception {
        var categories=body(call("GET","/api/categories",null),200);
        assertEquals(7,categories.size());
        assertEquals("의료",categories.get(1).path("name").asText());
        var created=body(call("POST","/api/transactions",expense()),201);
        long id=created.path("id").asLong(); assertEquals(-12000,created.path("amount").asLong());
        assertEquals("식비 / 카페",created.path("category").asText());
        assertEquals("테스트 카드",created.path("paymentMethod").asText());
        var income=body(call("POST","/api/transactions","""
            {"name":"급여","date":"2026-11-01","amount":100000,"categoryId":"SALARY","type":"income"}
            """),201);
        assertEquals("INCOME",income.path("categoryId").asText());
        var day=body(call("GET","/api/transactions?month=2026-11",null),200).get(0).path("days").get(0);
        assertEquals(12000,day.path("summary").path("expense").asLong());
        assertEquals(100000,day.path("summary").path("income").asLong());
        assertEquals(2,day.path("transactions").size());
        var updated=body(call("PATCH","/api/transactions/"+id,"{\"amount\":15000,\"description\":null}"),200);
        assertEquals("점심",updated.path("name").asText()); assertEquals("",updated.path("description").asText());
        assertEquals("테스트 카드",updated.path("paymentMethod").asText());
        assertEquals(85000,body(call("GET","/api/dashboard?month=2026-11",null),200).path("balance").asLong());
        body(call("PATCH","/api/transactions/"+id,"{\"amount\":-1}"),400);
        body(call("PATCH","/api/transactions/"+id,"{\"name\":null}"),400);
        body(call("PATCH","/api/transactions/"+id,"{\"unexpected\":1}"),400);
        body(call("PATCH","/api/transactions/"+id,"{\"amount\":1.5}"),400);
        assertEquals(15000,db.queryForObject("SELECT amount FROM ledger WHERE id=?",Long.class,id));
        assertEquals(204,call("DELETE","/api/transactions/"+id,null).statusCode());
        body(call("GET","/api/transactions/"+id,null),404);
        assertEquals(100000,body(call("GET","/api/dashboard?month=2026-11",null),200).path("balance").asLong());
        assertEquals(1,body(call("GET","/api/transactions",null),200).size());
    }

    @Test void inputValidationAndCorsAndSwagger() throws Exception {
        body(call("POST","/api/transactions",expense().replace("12000","-12000")),400);
        body(call("POST","/api/transactions",expense().replace("food","UNKNOWN")),400);
        body(call("GET","/api/transactions?month=wrong",null),400);
        body(call("GET","/api/forecasts?fromMonth=2026-12&toMonth=2026-11",null),400);
        var response=http.send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/transactions/1"))
            .header("Origin","http://localhost:5173").header("Access-Control-Request-Method","PATCH")
            .method("OPTIONS",HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(200,response.statusCode());
        assertTrue(response.headers().firstValue("Access-Control-Allow-Methods").orElse("").contains("PATCH"));
        var spec=body(call("GET","/v3/api-docs",null),200);
        assertTrue(spec.path("paths").has("/api/chat/messages"));
        assertTrue(spec.path("paths").has("/api/transactions/{id}"));
        String chatRef=spec.path("paths").path("/api/chat/messages").path("post").path("requestBody").path("content").path("application/json").path("schema").path("$ref").asText();
        var chatSchema=spec.path("components").path("schemas").path(chatRef.substring(chatRef.lastIndexOf('/')+1));
        assertFalse(chatSchema.path("properties").has("requestId"));
        assertTrue(chatSchema.path("properties").has("content"));
        assertFalse(chatSchema.path("properties").has("amount"));
        assertEquals(200,call("GET","/swagger-ui/index.html",null).statusCode());
    }

    void confirmed() {
        revision.save(LocalDate.now(clock).minusYears(1),LocalDate.now(clock).minusDays(1));
    }
    ForecastContracts.Response prediction(String month) {
        return new ForecastContracts.Response(month,LocalDate.now(clock).minusDays(1),LocalDate.now(clock).minusYears(1),"test-model",15000,
            List.of(new ForecastContracts.CategoryForecast(Category.FOOD,"TIMESFM",1000,14000,15000,null,null,List.of(),List.of())),List.of("test"));
    }
    @Test void forecastsPersistCoalesceInvalidateAndKeepOldResultOnFailure() throws Exception {
        confirmed();
        when(model.forecast(any())).thenAnswer(c->prediction(((ForecastContracts.Request)c.getArgument(0)).month()));
        forecasts.process(); forecasts.process();
        verify(model,times(1)).forecast(argThat(r->r.month().equals(YearMonth.now(clock).toString())));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM forecast_result",Integer.class));
        var listed=body(call("GET","/api/forecasts",null),200).path("forecasts");
        assertEquals(1,listed.size());
        var first=listed.get(0);
        assertEquals("READY",first.path("status").asText()); assertFalse(first.path("stale").asBoolean());
        assertEquals(15000,first.path("categories").get(0).path("predictedAmount").asLong());
        assertTrue(first.path("intervalLevel").isNull());
        body(call("POST","/api/transactions",expense()),201);
        var stale=body(call("GET","/api/forecasts",null),200).path("forecasts").get(0);
        assertEquals("PENDING",stale.path("status").asText()); assertTrue(stale.path("stale").asBoolean());
        doThrow(new AdviceUnavailable(502,"TIMESFM_UNAVAILABLE","test")).when(model).forecast(any());
        forecasts.process();
        var failed=body(call("GET","/api/forecasts",null),200).path("forecasts").get(0);
        assertEquals("FAILED",failed.path("status").asText()); assertEquals(15000,failed.path("estimatedTotal").asLong());
        assertTrue(failed.path("stale").asBoolean());
        body(call("POST","/api/forecasts/refresh",null),202);
        assertEquals("PENDING",forecasts.month(YearMonth.now(clock)).status());
    }

    @Test void changeDuringInferenceDoesNotLabelResultCurrent() {
        confirmed();
        when(model.forecast(any())).thenAnswer(c->prediction(((ForecastContracts.Request)c.getArgument(0)).month()));
        forecasts.process(); revision.changed();
        doAnswer(c->{ revision.changed(); return prediction(((ForecastContracts.Request)c.getArgument(0)).month()); }).when(model).forecast(any());
        forecasts.process();
        assertTrue(forecasts.month(YearMonth.now(clock)).stale());
        assertEquals("PENDING",forecasts.month(YearMonth.now(clock)).status());
    }

    @Test void missingHistoryDoesNotCallModelAndSettingsSurviveServiceReads() throws Exception {
        forecasts.process(); verifyNoInteractions(model);
        assertEquals("INSUFFICIENT_HISTORY",forecasts.month(YearMonth.now(clock)).status());
        body(call("PUT","/api/settings/history",json.writeValueAsString(Map.of("historyStart",LocalDate.now(clock).minusYears(1),"historyComplete",true))),200);
        assertEquals(LocalDate.now(clock).minusDays(1).toString(),body(call("GET","/api/settings/history",null),200).path("confirmedThrough").asText());
        revision.save(LocalDate.now(clock).minusYears(1),YearMonth.now(clock).atDay(1).minusDays(2));
        assertEquals("INSUFFICIENT_HISTORY",forecasts.month(YearMonth.now(clock)).status());
    }

    @Test void monthEndConfirmationIsEnoughAndLegacyFutureForecastIsHidden() {
        var current=YearMonth.now(clock);
        revision.save(current.minusYears(1).atDay(1),current.atDay(1).minusDays(1));
        when(model.forecast(any())).thenAnswer(c->prediction(((ForecastContracts.Request)c.getArgument(0)).month()));
        forecasts.process();
        assertEquals("READY",forecasts.month(current).status());
        verify(model,times(1)).forecast(argThat(r->r.month().equals(current.toString())));
        db.update("INSERT INTO forecast_result(`month`,category_id,amount,generated_at) VALUES(?,?,?,?)",
            current.plusMonths(1).toString(),"FOOD",99999,LocalDateTime.now(clock));
        var future=forecasts.month(current.plusMonths(1));
        assertEquals("NOT_AVAILABLE",future.status());
        assertNull(future.estimatedTotal());
        assertNull(future.generatedAt());
        assertTrue(future.categories().isEmpty());
    }

    @Test void chatPersistsFourFieldsAndLoadsFollowupContext() throws Exception {
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(ChatContracts.Intent.CLARIFY,null,List.of(),null,null,null,"예산이 얼마인가요?"));
        var result=body(call("POST","/api/chat/messages","{\"content\":\"식비 상담\"}"),201);
        assertEquals("NEEDS_CLARIFICATION",result.path("status").asText());
        assertEquals("assistant",result.path("assistantMessage").path("role").asText());
        var messages=body(call("GET","/api/chat/messages",null),200).path("messages");
        assertEquals(2,messages.size()); assertEquals(4,messages.get(0).size());
        assertFalse(messages.get(1).has("result"));
        body(call("POST","/api/chat/messages","{\"content\":\"50만원\"}"),201);
        verify(llm).interpret(argThat(r->r.history().size()==2&&r.message().equals("50만원")),any());
    }
    @Test void chatFailureKeepsQuestionAndSuccessfulResponseReturnsEvidence() throws Exception {
        when(llm.interpret(any(),any())).thenThrow(new AdviceUnavailable(503,"LLM_NOT_CONFIGURED","test"));
        body(call("POST","/api/chat/messages","{\"content\":\"식비\"}"),503);
        assertEquals(1,body(call("GET","/api/chat/messages",null),200).path("messages").size());
        confirmed();
        doReturn(new ChatContracts.Analysis(ChatContracts.Intent.BUDGET_CHECK,YearMonth.now(clock).toString(),List.of(Category.FOOD),20000L,null,null,null)).when(llm).interpret(any(),any());
        when(model.forecast(any())).thenReturn(prediction(YearMonth.now(clock).toString()));
        when(llm.explain(anyString(),any())).thenReturn("예산은 5000원 남습니다.");
        var ok=body(call("POST","/api/chat/messages","{\"content\":\"2만원 예산\"}"),201);
        assertEquals(5000,ok.path("result").path("budget").path("remaining").asLong());
        var saved=body(call("GET","/api/chat/messages",null),200).path("messages");
        assertEquals("예산은 5000원 남습니다.",saved.get(saved.size()-1).path("content").asText());
        assertEquals(4,saved.get(saved.size()-1).size());
    }
    @Test void schemaHasExactlyFourBusinessTablesAndRemovedApisAreAbsent() throws Exception {
        var tables=db.queryForList("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_TYPE='BASE TABLE'",String.class);
        var business=tables.stream().map(String::toLowerCase).filter(n->!n.equals("flyway_schema_history")).sorted().toList();
        assertEquals(List.of("category","chat_message","forecast_result","ledger"),business);
        assertEquals(404,call("GET","/api/recurring-incomes",null).statusCode());
        assertEquals(404,call("GET","/api/fixed-expenses",null).statusCode());
        body(call("POST","/api/transactions",expense().replace("\"type\":\"expense\"","\"type\":\"expense\",\"expenseKind\":\"FIXED\"")),400);
    }

    @Test void incomeNeedsOnlySourceAndAmountAndCannotBecomeExpenseWithoutCategory() throws Exception {
        String today=LocalDate.now(clock).toString();
        var income=body(call("POST","/api/transactions", """
            {"name":"아르바이트 급여","amount":250000,"type":"income"}
            """),201);
        long id=income.path("id").asLong();
        assertEquals(250000,income.path("amount").asLong());
        assertEquals("INCOME",income.path("categoryId").asText());
        assertEquals(today,income.path("date").asText());
        assertTrue(income.path("paymentMethod").isNull());
        var corrected=body(call("PATCH","/api/transactions/"+id, """
            {"name":"용돈","categoryId":"FOOD","paymentMethod":"잘못 남은 카드"}
            """),200);
        assertEquals("INCOME",corrected.path("categoryId").asText());
        assertTrue(corrected.path("paymentMethod").isNull());
        assertEquals(today,corrected.path("date").asText());
        body(call("PATCH","/api/transactions/"+id,"{\"type\":\"expense\"}"),400);
        var expense=body(call("PATCH","/api/transactions/"+id, """
            {"type":"expense","categoryId":"SHOPPING","paymentMethod":"카드"}
            """),200);
        assertEquals(-250000,expense.path("amount").asLong());
        var again=body(call("PATCH","/api/transactions/"+id,"{\"type\":\"income\"}"),200);
        assertEquals(250000,again.path("amount").asLong());
        assertEquals("INCOME",again.path("categoryId").asText());
        assertTrue(again.path("paymentMethod").isNull());
        body(call("POST","/api/transactions","{\"name\":\"점심\",\"amount\":5000,\"type\":\"expense\"}"),400);
        body(call("POST","/api/transactions","{\"name\":\"용돈\",\"amount\":-100,\"type\":\"income\"}"),400);
        var dashboard=body(call("GET","/api/dashboard?month="+YearMonth.now(clock),null),200);
        assertEquals(250000,dashboard.path("balance").asLong());
    }

    @Test void streamsDeltasThenPersistsOnlyCompletedAnswer() throws Exception {
        var today=LocalDate.now(clock);
        revision.save(today.minusDays(180),today.minusDays(1));
        when(llm.interpret(any(),any())).thenReturn(new ChatContracts.Analysis(ChatContracts.Intent.FORECAST_EXPENSES,
            YearMonth.now(clock).toString(),List.of(Category.FOOD),null,null,null,null));
        when(model.forecast(any())).thenReturn(new ForecastContracts.Response(YearMonth.now(clock).toString(),
            today.minusDays(1),today.minusDays(180),"test",12000,List.of(),List.of()));
        when(llm.explainStream(anyString(),any(),any())).thenAnswer(call -> {
            java.util.function.Consumer<String> delta=call.getArgument(2);
            delta.accept("약 1만 "); delta.accept("2천 원이에요.\n확인해보세요.");
            return "약 1만 2천 원이에요.\n확인해보세요.";
        });
        var response=call("POST","/api/chat/messages/stream","{\"content\":\"식비 예상 알려줘\"}");
        assertEquals(200,response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("text/event-stream"));
        assertTrue(response.body().contains("event:delta"),response.body());
        assertTrue(response.body().contains("event:done"));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM chat_message",Integer.class));
        assertEquals("약 1만 2천 원이에요.\n확인해보세요.",db.queryForObject("SELECT content FROM chat_message WHERE role='assistant'",String.class));
        doAnswer(call -> {
            java.util.function.Consumer<String> delta=call.getArgument(2); delta.accept("미완성");
            throw new AdviceUnavailable(502,"OPENAI_UNAVAILABLE","연결이 끊겼어요.");
        }).when(llm).explainStream(anyString(),any(),any());
        var failed=call("POST","/api/chat/messages/stream","{\"content\":\"다시 알려줘\"}");
        assertTrue(failed.body().contains("event:error"));
        assertFalse(failed.body().contains("event:done"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE role='assistant'",Integer.class));
    }
}
