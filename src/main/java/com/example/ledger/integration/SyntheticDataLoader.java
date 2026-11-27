package com.example.ledger.integration;
import com.example.ledger.common.LedgerTypes.Category;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
@Component
@Profile("synthetic")
public class SyntheticDataLoader implements ApplicationRunner {
    @Value("${app.synthetic.directory:data/synthetic}") private String directory;
    private final JdbcTemplate db; private final DataRevision settings;
    public SyntheticDataLoader(JdbcTemplate db,DataRevision settings) { this.db=db;this.settings=settings; }
    @Override @Transactional public void run(ApplicationArguments args) throws Exception {
        var file=Path.of(directory,"transactions.json");
        if(!Files.exists(file)) throw new IllegalStateException("python scripts/generate_synthetic_data.py 를 먼저 실행해주세요.");
        var json=new JsonMapper();
        for(var row:json.readTree(Files.readString(file))) {
            String description=row.path("description").asText();
            if(!description.startsWith("[SYNTHETIC]")) throw new IllegalArgumentException("합성 데이터 표시가 필요합니다.");
            String name=row.hasNonNull("name")?row.path("name").asText():description.substring(0,Math.min(100,description.length()));
            String category=row.has("categoryId")?row.path("categoryId").asText():row.path("category").asText();
            db.update("UPDATE ledger SET name=? WHERE description=?",name,description);
            db.update("INSERT INTO ledger(name,date,amount,category_id,type,description) SELECT ?,?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM ledger WHERE description=?)",
                name,LocalDate.parse(row.path("date").asText()),row.path("amount").asLong(),Category.fromCode(category).name(),row.path("type").asText().toUpperCase(Locale.ROOT),description,description);
        }
        // Explicit synthetic profile uses the generator's known complete interval.
        var metadata=json.readTree(Files.readString(Path.of(directory,"metadata.json")));
        settings.save(LocalDate.parse(metadata.path("historyStart").asText()),LocalDate.parse(metadata.path("actualThrough").asText()));
    }
}
