package com.example.ledger.integration;

import java.time.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/settings/history")
public class SettingsController {
    private final DataRevision state;
    private final Clock clock;
    public SettingsController(DataRevision state, Clock clock) { this.state=state; this.clock=clock; }
    public record HistoryRequest(@NotNull LocalDate historyStart, @NotNull Boolean historyComplete, LocalDate confirmedThrough) {}
    @GetMapping public DataRevision.State get() { return state.read(); }
    @PutMapping public DataRevision.State save(@Valid @RequestBody HistoryRequest r) {
        var today = LocalDate.now(clock);
        var through = r.confirmedThrough() == null ? today.minusDays(1) : r.confirmedThrough();
        if (r.historyStart().isBefore(today.minusYears(5)) || !r.historyStart().isBefore(today)
            || through.isBefore(r.historyStart()) || !through.isBefore(today)) {
            throw new IllegalArgumentException("기록 기간은 최근 5년부터 어제까지 지정해주세요.");
        }
        return state.save(r.historyStart(), r.historyComplete() ? through : null);
    }
}
