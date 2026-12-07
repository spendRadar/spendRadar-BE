package com.example.ledger.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.example.ledger.advice.AdviceUnavailable;
import com.example.ledger.chat.ChatContracts;
import com.example.ledger.forecast.TimesFmClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AiClientsTest {
    private HttpServer server;
    private AiSettings settings;
    private final JsonMapper json = new JsonMapper();
    private final AtomicReference<JsonNode> requestBody = new AtomicReference<>();
    private final AtomicReference<String> auth = new AtomicReference<>();
    private String response;
    private int status = 200;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestBody.set(json.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        settings = new AiSettings("test-only-key", "gpt-5.4-mini", url, url, "test-service-token", 5, 90);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void serializesDatesAndChecksTimesFmPredictionCoverage() {
        response = """
            {"modelId":"test-only","predictions":[{"id":"FOOD","date":"2026-10-14","amount":123}]}
            """;
        var client = new TimesFmClient(settings, new AiHttpClient(settings));
        var result = client.forecast(List.of(new TimesFmClient.Series("FOOD",
            List.of(new TimesFmClient.Observation(LocalDate.of(2026, 10, 13), 100)))),
            LocalDate.of(2026, 10, 14), 1);
        assertEquals(123, result.predictions().getFirst().amount());
        assertEquals("2026-10-14", requestBody.get().path("start").asText());
        assertEquals("Bearer test-service-token", auth.get());
        response = """
            {"modelId":"test-only","predictions":[{"id":"OTHER","date":"2026-10-14","amount":123}]}
            """;
        assertThrows(AdviceUnavailable.class, () -> client.forecast(List.of(new TimesFmClient.Series("FOOD", List.of())),
            LocalDate.of(2026, 10, 14), 1));
    }

    @Test
    void usesResponsesStructuredOutputsAndParsesTheMessageEnvelope() {
        var analysis = new ChatContracts.Analysis(ChatContracts.Intent.BUDGET_CHECK,
            "2026-10", List.of(), 300000L, null, null, null);
        response = json.writeValueAsString(Map.of("status", "completed", "output", List.of(
            Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", json.writeValueAsString(analysis)))))));
        var result = new OpenAiClient(settings, new AiHttpClient(settings)).interpret(
            new ChatContracts.Request("이번 달 30만원으로 될까?", List.of(), null, false), LocalDate.of(2026, 10, 14));
        assertEquals(300000, result.budget());
        assertFalse(requestBody.get().path("store").asBoolean());
        assertEquals("json_schema", requestBody.get().path("text").path("format").path("type").asText());
        assertTrue(requestBody.get().path("instructions").asText().contains("2026-10-14"));
        assertEquals("Bearer test-only-key", auth.get());
    }

    @Test
    void rejectsIncompleteAndUpstreamErrorsWithoutExposingTheirBody() {
        var client = new OpenAiClient(settings, new AiHttpClient(settings));
        response = "{\"status\":\"incomplete\",\"output\":[]}";
        assertEquals("LLM_INVALID_RESPONSE", assertThrows(AdviceUnavailable.class,
            () -> client.explain("질문", Map.of())).code());
        response = "secret upstream details";
        status = 401;
        var error = assertThrows(AdviceUnavailable.class, () -> client.explain("질문", Map.of()));
        assertFalse(error.getMessage().contains(response));
        assertEquals("OPENAI_UNAVAILABLE", error.code());
    }

    @Test void streamsTextBeforeCompletionAndPreservesKoreanAndLineBreaks() throws Exception {
        var observed=new java.util.concurrent.CountDownLatch(1);
        var upstreamFailure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        server.createContext("/stream", exchange -> {
            try {
                var body=json.readTree(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                assertTrue(body.path("stream").asBoolean());
                exchange.getResponseHeaders().add("Content-Type","text/event-stream");
                exchange.sendResponseHeaders(200,0);
                var out=exchange.getResponseBody();
                out.write(("data: "+json.writeValueAsString(Map.of("type","response.output_text.delta","delta","식비는 약 "))+"\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                assertTrue(observed.await(3,java.util.concurrent.TimeUnit.SECONDS),"First delta must arrive before response completes");
                out.write(("data: "+json.writeValueAsString(Map.of("type","response.output_text.delta","delta","86만 원이에요.\n주말 지출을 확인해보세요."))+"\n\n"+
                    "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n").getBytes(StandardCharsets.UTF_8));
                out.close();
            } catch(Throwable e) { upstreamFailure.set(e); }
            finally { exchange.close(); }
        });
        var streamingSettings=new AiSettings("test-key","test-model",settings.openaiBaseUrl()+"/stream", "", "",5,90);
        // Use a path-specific handler at /stream/responses.
        var parts=new ArrayList<String>();
        String answer=new OpenAiClient(streamingSettings,new AiHttpClient(streamingSettings)).explainStream("질문",Map.of(),part -> {
            parts.add(part); observed.countDown();
        });
        assertNull(upstreamFailure.get());
        assertEquals(2,parts.size());
        assertEquals("식비는 약 86만 원이에요.\n주말 지출을 확인해보세요.",answer);
    }

    @Test void neverTreatsTruncatedUpstreamAsCompletedAnswer() {
        server.createContext("/truncated",exchange -> {
            exchange.getResponseHeaders().add("Content-Type","text/event-stream");
            byte[] bytes="data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,bytes.length);
            exchange.getResponseBody().write(bytes); exchange.close();
        });
        var opts=new AiSettings("test-key","test-model",settings.openaiBaseUrl()+"/truncated","","",5,90);
        var parts=new ArrayList<String>();
        assertThrows(AdviceUnavailable.class,()->new OpenAiClient(opts,new AiHttpClient(opts)).explainStream("질문",Map.of(),parts::add));
        assertEquals(List.of("partial"),parts);
    }

    @Test void defaultsOmittedPurchaseMonthAndPreservesAdjustmentParameters() {
        var analysis=new ChatContracts.Analysis(ChatContracts.Intent.CATEGORY_PURCHASE_CHECK,null,
            List.of(com.example.ledger.common.LedgerTypes.Category.SHOPPING),null,10000L,null,null,
            "FORECAST",com.example.ledger.common.LedgerTypes.Category.FOOD);
        response=json.writeValueAsString(Map.of("status","completed","output",List.of(Map.of("type","message","content",
            List.of(Map.of("type","output_text","text",json.writeValueAsString(analysis)))))));
        var result=new OpenAiClient(settings,new AiHttpClient(settings)).interpret(
            new ChatContracts.Request("양말 살까?",List.of(),null,false),LocalDate.of(2026,12,4));
        assertEquals("2026-12",result.month());assertEquals("FORECAST",result.comparisonBasis());
        assertNull(result.budget());assertEquals(com.example.ledger.common.LedgerTypes.Category.FOOD,result.adjustmentCategory());
    }

    @Test void rejectedPurchaseUsesExplanationWithoutFeasibleTransferInstructions() {
        response=json.writeValueAsString(Map.of("status","completed","output",List.of(Map.of("type","message","content",
            List.of(Map.of("type","output_text","text","{\"answer\":\"식비만으로는 부족해요.\"}"))))));
        var result=new OpenAiClient(settings,new AiHttpClient(settings)).explain("노트북 구매",Map.of(
            "purchaseAdjustment",Map.of("assessment","EXCEEDS_REMAINING_FORECAST")));
        assertEquals("식비만으로는 부족해요.",result);
        var instructions=requestBody.get().path("instructions").asString();
        assertTrue(instructions.contains("지정한 카테고리만 줄여서는 충당하기 어려운"));
        assertFalse(instructions.contains("assessment=CONDITIONAL_ONLY"));
    }
}
