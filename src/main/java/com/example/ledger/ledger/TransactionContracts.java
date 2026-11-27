package com.example.ledger.ledger;
import com.example.ledger.common.LedgerTypes.Category;
import java.time.LocalDate;
import java.util.List;
import jakarta.validation.constraints.*;
public final class TransactionContracts {
    public record Request(@NotBlank @Size(max=100) String name, LocalDate date,
        @NotNull @Positive @Max(1000000000000L) Long amount, Category categoryId,
        @NotNull @Pattern(regexp="income|expense") String type, @Size(max=200) String description,
        @Size(max=100) String paymentMethod) {}
    public record Transaction(long id, String name, LocalDate date, String categoryId, String category,
        long amount, String type, String description, String paymentMethod) {}
    public record Patch(@Size(max=100) String name, LocalDate date, @Positive @Max(1000000000000L) Long amount,
        Category categoryId, @Pattern(regexp="income|expense") String type, @Size(max=200) String description,
        @Size(max=100) String paymentMethod) {}
    public record Totals(long expense, long income) {}
    public record Day(LocalDate date, Totals summary, List<Transaction> transactions) {}
    public record Month(int year, int month, List<Day> days) {}
}
