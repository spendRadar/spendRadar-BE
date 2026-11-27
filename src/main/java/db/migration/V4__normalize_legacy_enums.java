package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Older Hibernate-created H2/MySQL databases used native ENUMs. Keep their values as VARCHAR. */
public class V4__normalize_legacy_enums extends BaseJavaMigration {
    @Override public void migrate(Context context) throws Exception {
        var c=context.getConnection();
        boolean mysql=c.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL");
        try(var s=c.createStatement()) {
            String drop=mysql?" DROP FOREIGN KEY ":" DROP CONSTRAINT ";
            s.execute("ALTER TABLE ledger"+drop+"fk_ledger_category");
            s.execute("ALTER TABLE fixed_expense"+drop+"fk_fixed_category");
            String alter=mysql?" MODIFY ":" ALTER COLUMN ";
            s.execute("ALTER TABLE ledger"+alter+"category VARCHAR(24) NOT NULL");
            s.execute("ALTER TABLE ledger"+alter+"type VARCHAR(16) NOT NULL");
            s.execute("ALTER TABLE ledger"+alter+"expense_kind VARCHAR(16) NULL");
            s.execute("ALTER TABLE fixed_expense"+alter+"category VARCHAR(24) NOT NULL");
            s.execute("ALTER TABLE ledger ADD CONSTRAINT fk_ledger_category FOREIGN KEY (category) REFERENCES category(id)");
            s.execute("ALTER TABLE fixed_expense ADD CONSTRAINT fk_fixed_category FOREIGN KEY (category) REFERENCES category(id)");
        }
    }
}
