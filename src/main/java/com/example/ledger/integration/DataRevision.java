package com.example.ledger.integration;
import java.time.LocalDate;
import java.time.YearMonth;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
/** Runtime coordination only: no settings/version table in the four-table schema. */
@Service
public class DataRevision {
    private State state;
    public DataRevision(@Value("${app.ai.history-start:}") String start,@Value("${app.ai.confirmed-through:}") String through) {
        state=new State(0,start.isBlank()?null:LocalDate.parse(start),through.isBlank()?null:LocalDate.parse(through));
    }
    public record State(long revision,LocalDate historyStart,LocalDate confirmedThrough) {
        public boolean complete(LocalDate today) { return historyStart!=null&&confirmedThrough!=null&&!confirmedThrough.isBefore(today.minusDays(1)); }
        public boolean completeForMonth(YearMonth month) {
            return historyStart!=null&&historyStart.isBefore(month.atDay(1))&&confirmedThrough!=null
                &&!confirmedThrough.isBefore(month.atDay(1).minusDays(1));
        }
    }
    public synchronized State read() { return state; }
    public void changed() {
        if(TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { increment(); }
            });
        } else increment();
    }
    private synchronized void increment() { state=new State(state.revision()+1,state.historyStart(),state.confirmedThrough()); }
    public synchronized State save(LocalDate start,LocalDate through) {
        state=new State(state.revision()+1,start,through); return state;
    }
}
