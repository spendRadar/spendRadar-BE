package com.example.ledger.chat;

import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/chat/messages")
public class StoredChatController {
    private final StoredChatService service;
    public StoredChatController(StoredChatService service) { this.service=service; }
    public record Request(@NotBlank @Size(max=2000) String content) {}
    @GetMapping public StoredChatService.History list(@RequestParam(required=false) Long afterId) {
        if(afterId!=null&&afterId<0) throw new IllegalArgumentException();
        return service.list(afterId);
    }
    @PostMapping public ResponseEntity<StoredChatService.Exchange> send(@Valid @RequestBody Request request) {
        var result=service.send(request.content());
        return ResponseEntity.status(201).body(result);
    }

    @PostMapping(value="/stream",produces="text/event-stream")
    public org.springframework.web.servlet.mvc.method.annotation.SseEmitter stream(@Valid @RequestBody Request request) {
        var emitter=new org.springframework.web.servlet.mvc.method.annotation.SseEmitter(900_000L);
        var closed=new java.util.concurrent.atomic.AtomicBoolean();
        var worker=Thread.ofVirtual().unstarted(() -> {
            java.util.function.Consumer<StoredChatService.StreamEvent> send=event -> {
                if(closed.get()) throw new StreamDisconnected();
                try { emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name(event.event()).data(event.data())); }
                catch(java.io.IOException | IllegalStateException e) { throw new StreamDisconnected(); }
            };
            try {
                send.accept(new StoredChatService.StreamEvent("status",java.util.Map.of("text","답변을 준비하고 있어요.")));
                var exchange=service.sendStreaming(request.content(),send);
                send.accept(new StoredChatService.StreamEvent("done",exchange));
                emitter.complete();
            } catch(StreamDisconnected e) { emitter.complete(); }
            catch(Exception e) {
                try {
                    String message=e instanceof com.example.ledger.advice.AdviceUnavailable a ? a.getMessage() : "응답 생성이 중단됐어요. 다시 시도해주세요.";
                    send.accept(new StoredChatService.StreamEvent("error",java.util.Map.of("message",message)));
                    emitter.complete();
                } catch(StreamDisconnected ignored) { emitter.complete(); }
            }
        });
        Runnable cancel=() -> { closed.set(true); worker.interrupt(); };
        emitter.onTimeout(cancel);
        emitter.onError(ignored -> cancel.run());
        emitter.onCompletion(cancel);
        worker.start();
        return emitter;
    }
    private static class StreamDisconnected extends RuntimeException {}
}
