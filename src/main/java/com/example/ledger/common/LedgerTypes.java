package com.example.ledger.common;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Locale;

public final class LedgerTypes {

    private LedgerTypes() {}

    public enum EntryType {
        INCOME,
        EXPENSE
    }

    public enum Category {
        FOOD,
        TRANSPORT,
        SHOPPING,
        HOUSING,
        HEALTH,
        LEISURE,
        INCOME,
        OTHER;

        @JsonCreator
        public static Category fromCode(String code) {
            String normalized = code.toUpperCase(Locale.ROOT);
            return normalized.equals("SALARY") ? INCOME : valueOf(normalized);
        }
    }

}

// 카테고리 enum 정의
