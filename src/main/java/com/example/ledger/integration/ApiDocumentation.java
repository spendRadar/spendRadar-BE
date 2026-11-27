package com.example.ledger.integration;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.*;

@Configuration
public class ApiDocumentation {
    @Bean OpenAPI ledgerApi() {
        return new OpenAPI().info(new Info().title("AI 가계부 백엔드 API").version("1.0.0")
            .description("단일 사용자 팀 개발용 API. 거래 입력 금액은 양수, /transactions 응답의 지출 금액은 음수입니다. 프론트 연결 가이드: docs/FRONTEND_HANDOFF.md"));
    }
}
