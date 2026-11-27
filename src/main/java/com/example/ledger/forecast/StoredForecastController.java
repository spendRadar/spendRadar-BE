package com.example.ledger.forecast;

import com.example.ledger.integration.DataRevision;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/forecasts")
public class StoredForecastController {
    private final StoredForecasts forecasts;
    private final DataRevision revision;
    public StoredForecastController(StoredForecasts forecasts,DataRevision revision) { this.forecasts=forecasts; this.revision=revision; }
    @GetMapping public StoredForecasts.Response list(@RequestParam(required=false) String fromMonth,@RequestParam(required=false) String toMonth) {
        return forecasts.list(fromMonth,toMonth);
    }
    @PostMapping("/refresh") @ResponseStatus(HttpStatus.ACCEPTED)
    public StoredForecasts.Response refresh() { revision.changed(); return forecasts.list(null,null); }
}
