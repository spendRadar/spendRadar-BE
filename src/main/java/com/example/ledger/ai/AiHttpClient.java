package com.example.ledger.ai;

import com.example.ledger.advice.AdviceUnavailable;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.io.IOException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class AiHttpClient {
    private final AiSettings settings;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = new JsonMapper();

    public AiHttpClient(AiSettings settings) {
        this.settings = settings;
    }

    public JsonNode post(String url, String token, Object body, String provider) {
        var request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(settings.timeoutSeconds()))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (token != null && !token.isBlank()) {
            request.header("Authorization", "Bearer " + token);
        }
        try {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                // 외부 응답 원문에는 키나 민감한 요청 정보가 있을 수 있어 사용자에게 전달하지 않습니다.
                throw new AdviceUnavailable(502, provider + "_UNAVAILABLE",
                    provider + " 호출에 실패했습니다. 서버 설정·인증·사용 한도를 확인해주세요.");
            }
            var result = json.readTree(response.body());
            if (result == null || !result.isObject()) {
                throw new IllegalArgumentException();
            }
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AdviceUnavailable(502, provider + "_UNAVAILABLE", "모델 호출이 중단되었습니다.");
        } catch (IOException e) {
            throw new AdviceUnavailable(502, provider + "_UNAVAILABLE", "모델 서버 연결 또는 응답 시간이 초과되었습니다.");
        } catch (AdviceUnavailable e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AdviceUnavailable(502, provider + "_INVALID_RESPONSE", "모델 응답 형식이 올바르지 않습니다.");
        }
    }

    /** Reads SSE incrementally; a deadline also closes a stalled response body. */
    public void stream(String url, String token, Object body, java.util.function.Consumer<JsonNode> event) {
        var request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(settings.timeoutSeconds()))
            .header("Content-Type", "application/json").header("Accept", "text/event-stream")
            .header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        try {
            var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try (var input=response.body(); var deadline=java.util.concurrent.Executors.newSingleThreadScheduledExecutor()) {
                deadline.schedule(() -> { try { input.close(); } catch(IOException ignored) {} },settings.timeoutSeconds(),java.util.concurrent.TimeUnit.SECONDS);
                if(response.statusCode()<200 || response.statusCode()>=300) {
                    deadline.shutdownNow();
                    throw new AdviceUnavailable(502,"OPENAI_UNAVAILABLE","AI 서버 호출에 실패했어요. 인증과 사용 한도를 확인해주세요.");
                }
                try (var reader=new java.io.BufferedReader(new java.io.InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8))) {
                    var data=new StringBuilder();
                    String line;
                    while((line=reader.readLine())!=null) {
                        if(line.isEmpty()) {
                            if(!data.isEmpty() && !"[DONE]".equals(data.toString())) event.accept(json.readTree(data.toString()));
                            data.setLength(0);
                        } else if(line.startsWith("data:")) {
                            if(!data.isEmpty()) data.append('\n');
                            data.append(line.substring(5).stripLeading());
                        }
                    }
                } finally { deadline.shutdownNow(); }
            }
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AdviceUnavailable(502,"OPENAI_UNAVAILABLE","응답 생성이 중단됐어요.");
        } catch(IOException e) {
            throw new AdviceUnavailable(502,"OPENAI_UNAVAILABLE","AI 서버 연결이 끊겼거나 응답 시간이 초과됐어요.");
        }
    }
}
