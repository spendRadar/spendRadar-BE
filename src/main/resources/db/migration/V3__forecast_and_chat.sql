CREATE TABLE ledger_settings (
 id INT PRIMARY KEY, revision BIGINT NOT NULL, history_start DATE,
 confirmed_through DATE
);
INSERT INTO ledger_settings(id,revision) VALUES(1,0);

CREATE TABLE forecast_run (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, forecast_month VARCHAR(7) NOT NULL,
 data_version BIGINT NOT NULL, as_of_date DATE NOT NULL,
 status VARCHAR(32) NOT NULL, model_id VARCHAR(100), error_code VARCHAR(80),
 created_at TIMESTAMP NOT NULL, generated_at TIMESTAMP NULL, payload LONGTEXT,
 CONSTRAINT uk_forecast_run UNIQUE(forecast_month,data_version,as_of_date)
);
CREATE TABLE forecast_result (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, run_id BIGINT NOT NULL,
 category_id VARCHAR(24) NOT NULL, actual_expense BIGINT NOT NULL,
 predicted_variable_expense BIGINT NOT NULL, scheduled_fixed_expense BIGINT NOT NULL,
 amount BIGINT NOT NULL, lower_bound BIGINT NULL, upper_bound BIGINT NULL,
 interval_level DOUBLE NULL,
 CONSTRAINT fk_forecast_run FOREIGN KEY(run_id) REFERENCES forecast_run(id),
 CONSTRAINT fk_forecast_category FOREIGN KEY(category_id) REFERENCES category(id),
 CONSTRAINT uk_forecast_category UNIQUE(run_id,category_id)
);
CREATE TABLE chat_message (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, role VARCHAR(16) NOT NULL,
 content LONGTEXT NOT NULL, created_at TIMESTAMP NOT NULL,
 request_id VARCHAR(36) NULL UNIQUE, reply_to BIGINT NULL UNIQUE,
 status VARCHAR(32) NOT NULL, result_json LONGTEXT, error_code VARCHAR(80),
 CONSTRAINT fk_chat_reply FOREIGN KEY(reply_to) REFERENCES chat_message(id)
);
