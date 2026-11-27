package com.example.ledger.ledger;

import com.example.ledger.ledger.TransactionContracts.*;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {
    private final TransactionService service;
    public TransactionController(TransactionService service) { this.service=service; }
    @GetMapping public List<Month> list(@RequestParam(required=false) String month) { return service.list(month); }
    @GetMapping("/{id}") public Transaction get(@PathVariable long id) { return service.get(id); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Transaction create(@Valid @RequestBody Request request) { return service.create(request); }
    @PatchMapping("/{id}") public Transaction patch(@PathVariable long id,
        @io.swagger.v3.oas.annotations.parameters.RequestBody(content=@io.swagger.v3.oas.annotations.media.Content(
            schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=Patch.class)))
        @RequestBody JsonNode patch) { return service.patch(id,patch); }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) { service.delete(id); }
}
