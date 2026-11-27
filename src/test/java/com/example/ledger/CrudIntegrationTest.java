package com.example.ledger;
import static org.junit.jupiter.api.Assertions.*;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import com.example.ledger.ledger.*;
import com.example.ledger.common.LedgerTypes.*;
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:crud4;DB_CLOSE_DELAY=-1","app.forecast.worker-enabled=false","app.ai.openai-key=","app.ai.timesfm-url="})
class CrudIntegrationTest {
 @Autowired LedgerService service;
 @Autowired JdbcTemplate db;
 @BeforeEach void clean(){db.update("DELETE FROM ledger");}
 @Test void legacyCrudAndMonthlyTotalsRemainAvailable(){
  var row=service.create(new LedgerContracts.LedgerRequest(LocalDate.of(2026,11,1),12000L,Category.FOOD,EntryType.EXPENSE,"점심"));
  service.create(new LedgerContracts.LedgerRequest(LocalDate.of(2026,11,2),100000L,Category.INCOME,EntryType.INCOME,"급여"));
  service.create(new LedgerContracts.LedgerRequest(LocalDate.of(2026,10,31),999L,Category.FOOD,EntryType.EXPENSE,"전월"));
  assertEquals(2,service.list("2026-11").size());assertEquals(88000,service.summary("2026-11").balance());
  service.update(row.id(),new LedgerContracts.LedgerRequest(LocalDate.of(2026,11,1),15000L,Category.FOOD,EntryType.EXPENSE,"수정"));
  assertEquals(15000,service.get(row.id()).amount());service.delete(row.id());assertEquals(0,service.summary("2026-11").expense());
 }
 @Test void dailyAggregationIncludesAllExpensesButNotIncomeOrEndDate(){
  var start=LocalDate.of(2026,11,1);
  service.create(new LedgerContracts.LedgerRequest(start,500L,Category.FOOD,EntryType.EXPENSE,"식비"));
  service.create(new LedgerContracts.LedgerRequest(start,700L,Category.HOUSING,EntryType.EXPENSE,"월세"));
  service.create(new LedgerContracts.LedgerRequest(start,9000L,Category.INCOME,EntryType.INCOME,"수입"));
  service.create(new LedgerContracts.LedgerRequest(start.plusDays(2),999L,Category.FOOD,EntryType.EXPENSE,"제외"));
  var days=service.dailyExpenses(start,start.plusDays(2));
  assertEquals(1200,days.getFirst().recordedExpense());assertEquals(0,days.getLast().recordedExpense());
  var food=service.categoryDailyExpenses(start,start.plusDays(2),List.of(Category.FOOD));
  assertEquals(500,food.getFirst().recordedExpense());assertEquals(1,food.getFirst().expenseTransactionCount());
 }
 @Test void invalidRangesAndMissingIdsAreRejected(){
  var day=LocalDate.of(2026,11,1);
  assertThrows(IllegalArgumentException.class,()->service.dailyExpenses(day,day));
  assertThrows(IllegalArgumentException.class,()->service.categoryDailyExpenses(day,day.plusYears(6),null));
  assertThrows(java.util.NoSuchElementException.class,()->service.get(Long.MAX_VALUE));
 }
}
