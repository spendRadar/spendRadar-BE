package com.example.ledger.ledger;
import com.example.ledger.common.LedgerTypes.*;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
public final class LedgerContracts {
    public record LedgerRequest(@NotNull LocalDate date, @NotNull @Positive @Max(1000000000000L) Long amount,
        @NotNull Category category, @NotNull EntryType type, @Size(max=200) String description) {}
    public record LedgerResponse(Long id, LocalDate date, long amount, Category category, EntryType type, String description) {}
    public record Summary(String month, long income, long expense, long balance) {}
    public record DailyExpense(LocalDate date, long recordedExpense, long transactionCount) {}
    public record CategoryDailyExpense(LocalDate date, Category category, long recordedExpense, long expenseTransactionCount) {}
}
