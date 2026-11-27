package com.example.ledger.chat;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Reset conversation context after migrations, before the server accepts requests. */
@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name="app.chat.clear-on-startup", havingValue="true", matchIfMissing=true)
public class ChatHistoryStartupReset implements InitializingBean {
    private final JdbcTemplate db;
    public ChatHistoryStartupReset(JdbcTemplate db) { this.db=db; }
    @Override public void afterPropertiesSet() { db.update("DELETE FROM chat_message"); }
}
