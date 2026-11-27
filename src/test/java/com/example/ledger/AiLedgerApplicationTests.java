package com.example.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
    "app.forecast.worker-enabled=false", "app.ai.openai-key=", "app.ai.timesfm-url=",
    "spring.datasource.url=jdbc:h2:mem:context;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=validate"
})
class AiLedgerApplicationTests {

    @Test
    void contextLoads() {}
}
