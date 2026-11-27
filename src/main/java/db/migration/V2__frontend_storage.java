package db.migration;

import java.sql.*;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Upgrade the existing H2/MySQL tables without recreating or deleting transactions. */
public class V2__frontend_storage extends BaseJavaMigration {
    @Override public void migrate(Context context) throws Exception {
        var c = context.getConnection();
        boolean mysql = c.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL");
        try (var s = c.createStatement()) {
            s.execute("CREATE TABLE category (id VARCHAR(24) PRIMARY KEY, name VARCHAR(40) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            s.execute("INSERT INTO category(id,name) VALUES ('FOOD','식비'),('TRANSPORT','교통'),('SHOPPING','쇼핑'),('HOUSING','주거'),('HEALTH','건강'),('LEISURE','여가'),('SALARY','급여'),('OTHER','기타')");
            s.execute("ALTER TABLE ledger ADD COLUMN name VARCHAR(100)");
            s.execute("ALTER TABLE ledger ADD COLUMN payment_method VARCHAR(100)");
            s.execute("UPDATE ledger SET name = CASE WHEN description IS NULL OR TRIM(description) = '' THEN '거래' ELSE SUBSTRING(description,1,100) END");
            s.execute(mysql ? "ALTER TABLE ledger MODIFY expense_kind VARCHAR(16) NULL" : "ALTER TABLE ledger ALTER COLUMN expense_kind DROP NOT NULL");
            // Hibernate may have generated native ENUMs; normalize both sides before adding FKs.
            if (mysql) {
                s.execute("ALTER TABLE ledger MODIFY category VARCHAR(24) NOT NULL");
                s.execute("ALTER TABLE fixed_expense MODIFY category VARCHAR(24) NOT NULL");
            }
            s.execute("ALTER TABLE ledger ADD CONSTRAINT fk_ledger_category FOREIGN KEY (category) REFERENCES category(id)");
            s.execute("ALTER TABLE fixed_expense ADD CONSTRAINT fk_fixed_category FOREIGN KEY (category) REFERENCES category(id)");
            s.execute("CREATE INDEX idx_transaction_date ON ledger(entry_date,id)");
        }
    }
}
