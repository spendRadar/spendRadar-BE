package com.example.ledger.ledger;

import com.example.ledger.common.LedgerTypes.*;
import com.example.ledger.integration.*;
import com.example.ledger.ledger.TransactionContracts.*;
import jakarta.validation.Validator;
import java.time.LocalDate;
import java.time.Clock;
import java.time.YearMonth;
import java.util.*;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@Transactional
public class TransactionService {
    private final LedgerRepository repo;
    private final DataRevision revision;
    private final CategoryCatalog categories;
    private final Validator validator;
    private final Clock clock;
    private final JsonMapper json = new JsonMapper();
    public TransactionService(LedgerRepository repo, DataRevision revision, CategoryCatalog categories, Validator validator, Clock clock) {
        this.repo=repo; this.revision=revision; this.categories=categories; this.validator=validator; this.clock=clock;
    }
    @Transactional(readOnly=true) public List<Month> list(String month) {
        List<Ledger> items;
        if (month == null) items = repo.findAll(Sort.by(Sort.Direction.DESC,"date","id"));
        else {
            var m=YearMonth.parse(month);
            items=repo.findByDateGreaterThanEqualAndDateLessThanOrderByDateDescIdDesc(m.atDay(1),m.plusMonths(1).atDay(1));
        }
        var months = new TreeMap<YearMonth, Map<LocalDate,List<Transaction>>>(Comparator.reverseOrder());
        // Resolve display names once per response, not once per transaction.
        var names=new HashMap<String,String>(); categories.list().forEach(c->names.put(c.id(),c.name()));
        for(var item:items) months.computeIfAbsent(YearMonth.from(item.date), ignored->new TreeMap<>(Comparator.reverseOrder()))
            .computeIfAbsent(item.date, ignored->new ArrayList<>()).add(view(item,names.get(item.category.name())));
        return months.entrySet().stream().map(m->new Month(m.getKey().getYear(),m.getKey().getMonthValue(),
            m.getValue().entrySet().stream().map(d->new Day(d.getKey(),new Totals(
                d.getValue().stream().filter(t->t.type().equals("expense")).mapToLong(t->-t.amount()).sum(),
                d.getValue().stream().filter(t->t.type().equals("income")).mapToLong(Transaction::amount).sum()),d.getValue())).toList())).toList();
    }
    @Transactional(readOnly=true) public Transaction get(long id) { return view(find(id)); }
    public Transaction create(Request r) { r=normalize(r); validate(r); revision.changed(); return save(new Ledger(),r); }
    public Transaction patch(long id, JsonNode patch) {
        if (!patch.isObject() || patch.isEmpty()) throw new IllegalArgumentException("변경할 필드를 지정해주세요.");
        revision.changed();
        var item=find(id);
        var before=new Request(item.name == null ? "거래" : item.name,item.date,item.amount,item.category,
            item.type.name().toLowerCase(Locale.ROOT),item.description,item.paymentMethod);
        ObjectNode merged=json.valueToTree(before);
        for(var field:patch.properties()) {
            if (!merged.has(field.getKey())) throw new IllegalArgumentException("지원하지 않는 필드입니다.");
            merged.set(field.getKey(),field.getValue());
        }
        if (patch.has("amount") && !patch.get("amount").isIntegralNumber()) throw new IllegalArgumentException("금액은 정수입니다.");
        Request r;
        try { r=json.treeToValue(merged,Request.class); } catch(RuntimeException e) { throw new IllegalArgumentException("입력 형식을 확인해주세요."); }
        r=normalize(r);
        validate(r);
        return save(item,r);
    }
    public void delete(long id) { revision.changed(); repo.delete(find(id)); }
    private Request normalize(Request r) {
        if (!"income".equals(r.type())) return r;
        return new Request(r.name(),r.date()==null?LocalDate.now(clock):r.date(),r.amount(),Category.INCOME,
            r.type(),r.description(),null);
    }
    private void validate(Request r) {
        if (r.date()==null || r.categoryId()==null || ("expense".equals(r.type()) && r.categoryId()==Category.INCOME))
            throw new IllegalArgumentException("지출 날짜와 지출 카테고리를 확인해주세요.");
        if (!validator.validate(r).isEmpty()) throw new IllegalArgumentException("필수값과 금액을 확인해주세요.");
    }
    private Transaction save(Ledger item,Request r) {
        item.apply(new LedgerContracts.LedgerRequest(r.date(),r.amount(),r.categoryId(),
            EntryType.valueOf(r.type().toUpperCase(Locale.ROOT)),r.description()));
        item.name=r.name().trim();
        item.paymentMethod=r.paymentMethod()==null?null:r.paymentMethod().trim();
        return view(repo.save(item));
    }
    private Ledger find(long id) { return repo.findById(id).orElseThrow(NoSuchElementException::new); }
    private Transaction view(Ledger item) { return view(item,categories.name(item.category.name())); }
    private Transaction view(Ledger item,String categoryName) {
        return new Transaction(item.id,item.name==null ? "거래" : item.name,item.date,item.category.name(),categoryName,
            item.type==EntryType.EXPENSE ? -item.amount : item.amount,
            item.type.name().toLowerCase(Locale.ROOT),item.description,item.paymentMethod);
    }
}
