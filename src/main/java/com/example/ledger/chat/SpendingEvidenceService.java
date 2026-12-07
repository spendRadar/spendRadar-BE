package com.example.ledger.chat;

import com.example.ledger.common.LedgerTypes.Category;
import com.example.ledger.ledger.TransactionContracts.Transaction;
import com.example.ledger.ledger.TransactionService;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/** Observations are aggregated from recorded expenses; never inferred by the LLM. */
@Service
public class SpendingEvidenceService {
    private final TransactionService transactions;
    public SpendingEvidenceService(TransactionService transactions) { this.transactions=transactions; }
    public record Merchant(String name,long amount,int count,long averageTicket) {}
    public record Entry(LocalDate date,String name,long amount) {}
    public record CategorySpending(Category category,String categoryName,long actualExpense,int transactionCount,
        Double previousThreeMonthSamePeriodAverage,Double increaseFromSamePeriod,
        List<Merchant> merchants,List<Entry> largestEntries) {}
    public record Evidence(String month,LocalDate actualThrough,boolean hasHistoricalComparison,
        List<CategorySpending> categories) {}

    private List<Transaction> expenses(YearMonth month,LocalDate through) {
        return transactions.list(month.toString()).stream().flatMap(m->m.days().stream())
            .flatMap(d->d.transactions().stream())
            .filter(t->t.type().equals("expense") && !t.date().isAfter(through)).toList();
    }
    public Evidence summarize(YearMonth month,List<Category> selected,LocalDate historyStart,LocalDate today) {
        LocalDate through=today.minusDays(1).isBefore(month.atEndOfMonth())?today.minusDays(1):month.atEndOfMonth();
        var rows=expenses(month,through);
        boolean comparable=!historyStart.isAfter(month.minusMonths(3).atDay(1)) && !month.isAfter(YearMonth.from(today));
        var previous=new EnumMap<Category,Long>(Category.class);
        int elapsed=Math.max(0,Math.min(month.lengthOfMonth(),through.getDayOfMonth()));
        if(through.isBefore(month.atDay(1))) elapsed=0;
        if(comparable) for(int i=1;i<=3;i++) {
            var past=month.minusMonths(i);
            for(var row:expenses(past,past.atDay(Math.max(1,Math.min(elapsed,past.lengthOfMonth()))))) {
                if(elapsed>0) previous.merge(Category.fromCode(row.categoryId()),Math.abs(row.amount()),Long::sum);
            }
        }
        var values=new ArrayList<CategorySpending>();
        for(var category:Category.values()) {
            if(category==Category.INCOME || (selected!=null && !selected.isEmpty() && !selected.contains(category))) continue;
            var group=rows.stream().filter(t->Category.fromCode(t.categoryId())==category).toList();
            if(group.isEmpty()) continue;
            long actual=group.stream().mapToLong(t->Math.abs(t.amount())).sum();
            var byMerchant=new TreeMap<String,List<Transaction>>();
            group.forEach(t->byMerchant.computeIfAbsent(t.name(),ignored->new ArrayList<>()).add(t));
            var merchants=byMerchant.entrySet().stream().map(e->{
                long amount=e.getValue().stream().mapToLong(t->Math.abs(t.amount())).sum();
                return new Merchant(e.getKey(),amount,e.getValue().size(),Math.round(amount/(double)e.getValue().size()));
            }).sorted(Comparator.comparingLong(Merchant::amount).reversed().thenComparing(Merchant::name)).limit(5).toList();
            var entries=group.stream().sorted(Comparator.comparingLong((Transaction t)->Math.abs(t.amount())).reversed()
                .thenComparing(Transaction::date)).limit(5).map(t->new Entry(t.date(),t.name(),Math.abs(t.amount()))).toList();
            Double avg=comparable?previous.getOrDefault(category,0L)/3.0:null;
            values.add(new CategorySpending(category,label(category),actual,group.size(),avg,avg==null?null:actual-avg,merchants,entries));
        }
        values.sort(Comparator.comparingDouble((CategorySpending c)->c.increaseFromSamePeriod()==null?c.actualExpense():c.increaseFromSamePeriod()).reversed());
        return new Evidence(month.toString(),through,comparable,values);
    }
    public static String label(Category category) {
        return switch(category) {
            case FOOD -> "식비"; case TRANSPORT -> "교통비"; case SHOPPING -> "쇼핑";
            case HOUSING -> "주거·통신"; case HEALTH -> "의료"; case LEISURE -> "문화·여가";
            case INCOME -> "수입"; case OTHER -> "기타";
        };
    }
}
