package com.example.ledger.forecast;
import com.example.ledger.advice.AdviceUnavailable;
import com.example.ledger.integration.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
@Service
public class StoredForecasts {
    private final JdbcTemplate db;
    private final DataRevision revision;
    private final ForecastService model;
    private final Clock clock;
    private final TransactionTemplate tx;
    // Status is ephemeral. Only the requested monthly category results are persisted.
    private final Map<YearMonth,Attempt> attempts=new ConcurrentHashMap<>();
    private final Map<YearMonth,Attempt> successful=new ConcurrentHashMap<>();
    private record Attempt(long version,LocalDate date,String status,String error) {}
    public StoredForecasts(JdbcTemplate db,DataRevision revision,ForecastService model,Clock clock,TransactionTemplate tx) {
        this.db=db; this.revision=revision; this.model=model; this.clock=clock; this.tx=tx;
    }
    public record CategoryResult(String categoryId,String categoryName,long predictedAmount,Long lowerBound,Long upperBound) {}
    public record MonthResult(String month,String status,boolean stale,String errorCode,
        OffsetDateTime generatedAt,Long estimatedTotal,List<CategoryResult> categories,Double intervalLevel) {}
    public record Response(List<MonthResult> forecasts) {}
    private record Row(CategoryResult value,LocalDateTime generated,Double interval) {}
    public Response list(String fromMonth,String toMonth) {
        var start=fromMonth==null?YearMonth.now(clock):YearMonth.parse(fromMonth);
        var end=toMonth==null?start:YearMonth.parse(toMonth);
        if(end.isBefore(start)||start.plusMonths(119).isBefore(end)) throw new IllegalArgumentException("최대 120개월 범위입니다.");
        var results=new ArrayList<MonthResult>();
        for(var m=start;!m.isAfter(end);m=m.plusMonths(1)) results.add(month(m));
        return new Response(results);
    }
    public MonthResult month(YearMonth month) {
        var today=LocalDate.now(clock); var current=YearMonth.from(today);
        // Hide forecasts produced ahead of month close by older application versions.
        if(month.isAfter(current)) return new MonthResult(month.toString(),"NOT_AVAILABLE",false,null,null,null,List.of(),null);
        boolean live=month.equals(current);
        var state=revision.read(); var attempt=attempts.get(month); var success=successful.get(month);
        boolean currentAttempt=attempt!=null&&attempt.version==state.revision()&&attempt.date.equals(today);
        var rows=db.query("SELECT f.*,c.name AS category_name FROM forecast_result f JOIN category c ON c.id=f.category_id WHERE f.`month`=? ORDER BY f.amount DESC,f.category_id",
            (rs,n)->new Row(new CategoryResult(rs.getString("category_id"),rs.getString("category_name"),rs.getLong("amount"),
                rs.getObject("lower_bound",Long.class),rs.getObject("upper_bound",Long.class)),rs.getObject("generated_at",LocalDateTime.class),
                rs.getObject("interval_level",Double.class)),month.toString());
        String status=live?(currentAttempt?attempt.status:"PENDING"):(rows.isEmpty()?"NOT_AVAILABLE":"READY");
        String error=currentAttempt?attempt.error:null;
        if(live&&!state.completeForMonth(month)) { status="INSUFFICIENT_HISTORY"; error="HISTORY_NOT_CONFIRMED"; }
        boolean stale=live&&!rows.isEmpty()&&(success==null||success.version!=state.revision()||!success.date.equals(today));
        return new MonthResult(month.toString(),status,stale,error,
            rows.isEmpty()?null:rows.getFirst().generated.atZone(clock.getZone()).toOffsetDateTime(),
            rows.isEmpty()?null:rows.stream().mapToLong(r->r.value.predictedAmount()).sum(),
            rows.stream().map(Row::value).toList(),rows.isEmpty()?null:rows.getFirst().interval);
    }
    public synchronized void process() {
        var today=LocalDate.now(clock);
        for(var month:List.of(YearMonth.from(today))) {
            var snapshot=revision.read(); var last=attempts.get(month);
            if(last!=null&&last.version==snapshot.revision()&&last.date.equals(today)) continue;
            attempts.put(month,new Attempt(snapshot.revision(),today,"PENDING",null));
            try {
                if(!snapshot.completeForMonth(month)) throw new AdviceUnavailable(422,"HISTORY_NOT_CONFIRMED","직전 월 말일까지 기록 완전성을 확인해주세요.");
                var result=model.forecast(new ForecastContracts.Request(month.toString(),snapshot.historyStart(),true,null));
                if(revision.read().revision()!=snapshot.revision()) continue;
                tx.executeWithoutResult(ignored->{
                    db.update("DELETE FROM forecast_result WHERE `month`=?",month.toString());
                    for(var c:result.categories()) db.update("INSERT INTO forecast_result(`month`,category_id,amount,generated_at) VALUES(?,?,?,?)",
                        month.toString(),c.category().name(),c.estimatedTotal(),LocalDateTime.now(clock));
                });
                var ok=new Attempt(snapshot.revision(),today,"READY",null);
                attempts.put(month,ok); successful.put(month,ok);
            } catch(AdviceUnavailable e) {
                attempts.put(month,new Attempt(snapshot.revision(),today,e.status()==422?"INSUFFICIENT_HISTORY":"FAILED",e.code()));
            } catch(RuntimeException e) {
                attempts.put(month,new Attempt(snapshot.revision(),today,"FAILED","FORECAST_FAILED"));
            }
        }
    }
    public void recoverInterrupted() { attempts.clear(); successful.clear(); revision.changed(); }
}
