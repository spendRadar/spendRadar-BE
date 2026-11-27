package db.migration;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import tools.jackson.databind.json.JsonMapper;

/** Archive the previous eight-table data before reducing the service schema to four tables. */
public class V5__four_business_tables extends BaseJavaMigration {
    @Override public void migrate(Context context) throws Exception {
        var c=context.getConnection();
        boolean mysql=c.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL");
        var archive=new LinkedHashMap<String,Object>();
        for(String table:List.of("category","ledger","recurring_income","fixed_expense","ledger_settings","forecast_run","forecast_result","chat_message")) {
            var rows=new ArrayList<Map<String,Object>>();
            try(var s=c.createStatement(); var rs=s.executeQuery("SELECT * FROM "+table)) {
                var meta=rs.getMetaData();
                while(rs.next()) {
                    var row=new LinkedHashMap<String,Object>();
                    for(int i=1;i<=meta.getColumnCount();i++) row.put(meta.getColumnName(i).toLowerCase(Locale.ROOT),rs.getString(i));
                    rows.add(row);
                }
            }
            archive.put(table,rows);
        }
        var directory=Path.of(context.getConfiguration().getPlaceholders().getOrDefault("fourTableBackupDir","data/migration-backups"));
        Files.createDirectories(directory);
        var backup=directory.resolve("before-v5-"+UUID.randomUUID()+".json");
        Files.writeString(backup,new JsonMapper().writeValueAsString(archive),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        // Fail before destructive DDL if the archive cannot be read back.
        if (new JsonMapper().readTree(Files.readString(backup)).size()!=8) throw new IllegalStateException("Migration archive verification failed");
        try(var s=c.createStatement()) {
            s.execute("CREATE TABLE forecast_four (id BIGINT AUTO_INCREMENT PRIMARY KEY, `month` VARCHAR(7) NOT NULL, category_id VARCHAR(24) NOT NULL, amount BIGINT NOT NULL, lower_bound BIGINT, upper_bound BIGINT, interval_level DOUBLE, generated_at TIMESTAMP NOT NULL, CONSTRAINT uk_forecast_four UNIQUE(`month`,category_id), CONSTRAINT fk_forecast_four_category FOREIGN KEY(category_id) REFERENCES category(id))");
            // Preserve the last successful snapshot per month. The full older history is in the archive.
            s.execute("INSERT INTO forecast_four(`month`,category_id,amount,lower_bound,upper_bound,interval_level,generated_at) SELECT r.forecast_month,f.category_id,f.amount,f.lower_bound,f.upper_bound,f.interval_level,r.generated_at FROM forecast_result f JOIN forecast_run r ON r.id=f.run_id WHERE r.status='READY' AND r.id=(SELECT MAX(r2.id) FROM forecast_run r2 WHERE r2.forecast_month=r.forecast_month AND r2.status='READY')");
            s.execute("DROP TABLE forecast_result");
            s.execute("DROP TABLE forecast_run");
            s.execute("ALTER TABLE forecast_four RENAME TO forecast_result");
            s.execute("DROP TABLE recurring_income");
            s.execute("DROP TABLE fixed_expense");
            s.execute("DROP TABLE ledger_settings");
            s.execute("ALTER TABLE ledger DROP COLUMN expense_kind");
            s.execute("ALTER TABLE ledger DROP COLUMN payment_method");
            s.execute("ALTER TABLE ledger RENAME COLUMN entry_date TO date");
            s.execute("ALTER TABLE ledger RENAME COLUMN category TO category_id");
            s.execute("UPDATE ledger SET name='거래' WHERE name IS NULL OR TRIM(name)=''");
            s.execute(mysql?"ALTER TABLE ledger MODIFY name VARCHAR(100) NOT NULL":"ALTER TABLE ledger ALTER COLUMN name SET NOT NULL");
            s.execute("ALTER TABLE chat_message "+(mysql?"DROP FOREIGN KEY ":"DROP CONSTRAINT ")+"fk_chat_reply");
            for(String column:List.of("request_id","reply_to","status","result_json","error_code"))
                s.execute("ALTER TABLE chat_message DROP COLUMN "+column);
        }
    }
}
