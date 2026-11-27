package com.example.ledger;
import static org.junit.jupiter.api.Assertions.*;
import java.sql.*;
import java.nio.file.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
class StorageMigrationTest {
 @TempDir Path folder;
 private Flyway flyway(String url,String target,Path backup){
  var config=Flyway.configure().dataSource(url,"sa","").baselineOnMigrate(true).baselineVersion("0")
    .placeholders(Map.of("fourTableBackupDir",backup.toString()));
  if(target!=null) config.target(target);
  return config.load();
 }
 @Test void upgradesLegacyThenEightTablesAndPreservesDataAndArchivesRemovedFields() throws Exception {
  var url="jdbc:h2:mem:migration4;DB_CLOSE_DELAY=-1";
  try(var c=DriverManager.getConnection(url,"sa","");var s=c.createStatement()){
   s.execute("CREATE TABLE ledger(id BIGINT AUTO_INCREMENT PRIMARY KEY,entry_date DATE NOT NULL,amount BIGINT NOT NULL,category ENUM('FOOD','SALARY') NOT NULL,type ENUM('EXPENSE','INCOME') NOT NULL,expense_kind ENUM('FIXED','VARIABLE') NOT NULL,description VARCHAR(200))");
   s.execute("INSERT INTO ledger(entry_date,amount,category,type,expense_kind,description) VALUES('2026-10-01',12300,'FOOD','EXPENSE','FIXED','기존 거래')");
  }
  flyway(url,"4",folder).migrate();
  try(var c=DriverManager.getConnection(url,"sa","");var s=c.createStatement()){
   s.execute("INSERT INTO recurring_income(name,amount,payment_day,active) VALUES('월급',100000,25,TRUE)");
   s.execute("UPDATE ledger SET payment_method='기존 카드'");
   s.execute("INSERT INTO chat_message(role,content,created_at,status,request_id,result_json) VALUES('user','기존 질문',CURRENT_TIMESTAMP,'COMPLETED','abc','{}')");
   s.execute("INSERT INTO chat_message(role,content,created_at,status,reply_to) VALUES('assistant','기존 답변',CURRENT_TIMESTAMP,'COMPLETED',1)");
   s.execute("INSERT INTO forecast_run(id,forecast_month,data_version,as_of_date,status,created_at,generated_at) VALUES(1,'2026-11',1,'2026-10-01','READY',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),(2,'2026-11',2,'2026-10-02','READY',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
   s.execute("INSERT INTO forecast_result(run_id,category_id,actual_expense,predicted_variable_expense,scheduled_fixed_expense,amount) VALUES(1,'FOOD',0,100,0,100),(2,'FOOD',0,200,0,200)");
  }
  var upgraded=flyway(url,null,folder);upgraded.migrate();upgraded.migrate();
  try(var c=DriverManager.getConnection(url,"sa","");var s=c.createStatement()){
   try(var r=s.executeQuery("SELECT name,amount,category_id,date FROM ledger")){assertTrue(r.next());assertEquals("기존 거래",r.getString(1));assertEquals(12300,r.getLong(2));assertEquals("FOOD",r.getString(3));}
   try(var r=s.executeQuery("SELECT amount FROM forecast_result")){assertTrue(r.next());assertEquals(200,r.getLong(1));assertFalse(r.next());}
   try(var r=s.executeQuery("SELECT COUNT(*) FROM chat_message")){assertTrue(r.next());assertEquals(2,r.getInt(1));}
   var actual=new TreeMap<String,Set<String>>();
   try(var r=s.executeQuery("SELECT TABLE_NAME,COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA='PUBLIC'")){
    while(r.next()) if(!r.getString(1).equals("flyway_schema_history")) actual.computeIfAbsent(r.getString(1).toLowerCase(),k->new TreeSet<>()).add(r.getString(2).toLowerCase());
   }
   assertEquals(Set.of("category","ledger","forecast_result","chat_message"),actual.keySet());
   assertEquals(Set.of("id","name","created_at"),actual.get("category"));
   assertEquals(Set.of("id","name","date","amount","category_id","type","description","payment_method"),actual.get("ledger"));
   assertEquals(Set.of("id","month","category_id","amount","lower_bound","upper_bound","interval_level","generated_at"),actual.get("forecast_result"));
   assertEquals(Set.of("id","role","content","created_at"),actual.get("chat_message"));
   assertThrows(SQLException.class,()->s.execute("INSERT INTO ledger(name,date,amount,category_id,type) VALUES('bad','2026-10-02',1,'INVALID','INCOME')"));
  }
  try(var paths=Files.list(folder)){
   var backup=paths.findFirst().orElseThrow();var data=new JsonMapper().readTree(Files.readString(backup));
   assertEquals(8,data.size());assertEquals("기존 카드",data.path("ledger").get(0).path("payment_method").asText());
   assertEquals("월급",data.path("recurring_income").get(0).path("name").asText());
   assertEquals(2,data.path("forecast_run").size());
  }
 }
 @Test void alignsCategoryLabelsAndMovesSalaryReferences() throws Exception {
  var url="jdbc:h2:mem:migration6;DB_CLOSE_DELAY=-1";
  flyway(url,"5",folder).migrate();
  try(var c=DriverManager.getConnection(url,"sa","");var s=c.createStatement()){
   s.execute("INSERT INTO ledger(name,date,amount,category_id,type) VALUES('salary','2026-10-01',9000,'SALARY','INCOME'),('clinic','2026-10-02',1000,'HEALTH','EXPENSE'),('other','2026-10-02',2000,'OTHER','EXPENSE')");
   s.execute("INSERT INTO forecast_result(`month`,category_id,amount,generated_at) VALUES('2026-10','SALARY',9000,CURRENT_TIMESTAMP),('2026-10','HEALTH',1000,CURRENT_TIMESTAMP)");
  }
  flyway(url,null,folder).migrate();
  try(var c=DriverManager.getConnection(url,"sa","");var s=c.createStatement()){
   try(var r=s.executeQuery("SELECT category_id, amount FROM ledger ORDER BY id")){
    assertTrue(r.next());assertEquals("INCOME",r.getString(1));assertEquals(9000,r.getLong(2));
    assertTrue(r.next());assertEquals("HEALTH",r.getString(1));assertEquals(1000,r.getLong(2));
    assertTrue(r.next());assertEquals("OTHER",r.getString(1));assertEquals(2000,r.getLong(2));
    assertFalse(r.next());
   }
   try(var r=s.executeQuery("SELECT c.name, f.amount FROM forecast_result f JOIN category c ON c.id=f.category_id ORDER BY f.amount")){
    assertTrue(r.next());assertEquals("의료",r.getString(1));assertEquals(1000,r.getLong(2));
    assertTrue(r.next());assertEquals("급여 / 부수입",r.getString(1));assertEquals(9000,r.getLong(2));
    assertFalse(r.next());
   }
  }
 }
 @Test void backupFailureStopsBeforeRemovingData() throws Exception {
  var url="jdbc:h2:mem:migrationBackupFailure;DB_CLOSE_DELAY=-1";
  flyway(url,"4",folder).migrate();var file=folder.resolve("not-a-directory");Files.writeString(file,"keep");
  assertThrows(RuntimeException.class,()->flyway(url,null,file).migrate());
  try(var c=DriverManager.getConnection(url,"sa","");var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM ledger_settings")){
   assertTrue(r.next());assertEquals(1,r.getInt(1));
  }
 }
}
