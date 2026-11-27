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
}
