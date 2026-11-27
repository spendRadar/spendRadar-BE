package com.example.ledger.ledger;

import com.example.ledger.common.LedgerTypes.*;
import com.example.ledger.ledger.LedgerContracts.*;
import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "ledger", indexes = @Index(name = "idx_ledger_date", columnList = "date"))
public class Ledger {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(name = "date", nullable = false)
    LocalDate date;

    @Column(nullable = false)
    long amount;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Enumerated(EnumType.STRING)
    @Column(name = "category_id", nullable = false, length = 24)
    Category category;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    EntryType type;

    @Column(length = 200)
    String description;

    @Column(length = 100, nullable = false)
    String name;

    @Column(name = "payment_method", length = 100)
    String paymentMethod;


    protected Ledger() {}

    void apply(LedgerRequest r) {
        date = r.date();
        amount = r.amount();
        category = r.category();
        type = r.type();
        description = r.description() == null ? "" : r.description().trim();
        if (name == null) name = description.isBlank() ? "거래" : description.substring(0, Math.min(100, description.length()));
    }

    LedgerResponse response() {
        return new LedgerResponse(
            id, date, amount, category, type, description
        );
    }
}
