package com.example.ledger.chat;
import com.example.ledger.integration.DataRevision;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
@Service
public class StoredChatService {
    private final JdbcTemplate db; private final ChatService chat;
    private final DataRevision settings; private final Clock clock;
    public StoredChatService(JdbcTemplate db,ChatService chat,DataRevision settings,Clock clock) {
        this.db=db; this.chat=chat; this.settings=settings; this.clock=clock;
    }
    public record Message(long id,String role,String content,OffsetDateTime createdAt) {}
    public record History(List<Message> messages) {}
    public record Exchange(String status,Message userMessage,Message assistantMessage,ChatContracts.Response result) {}
    private org.springframework.jdbc.core.RowMapper<Message> mapper() {
        return (rs,n)->new Message(rs.getLong("id"),rs.getString("role"),rs.getString("content"),
            rs.getObject("created_at",LocalDateTime.class).atZone(clock.getZone()).toOffsetDateTime());
    }
    public History list(Long afterId) {
        return new History(db.query("SELECT * FROM chat_message WHERE id>? ORDER BY id",mapper(),afterId==null?0:afterId));
    }
    private Message insert(String role,String content) {
        var now=LocalDateTime.now(clock); var key=new GeneratedKeyHolder();
        db.update(c->{ var s=c.prepareStatement("INSERT INTO chat_message(role,content,created_at) VALUES(?,?,?)",java.sql.Statement.RETURN_GENERATED_KEYS);
            s.setString(1,role);s.setString(2,content);s.setObject(3,now);return s; },key);
        return new Message(Objects.requireNonNull(key.getKey()).longValue(),role,content,now.atZone(clock.getZone()).toOffsetDateTime());
    }
    public synchronized Exchange send(String content) {
        return sendInternal(content,null);
    }
    public record StreamEvent(String event,Object data) {}
    public synchronized Exchange sendStreaming(String content,java.util.function.Consumer<StreamEvent> sink) {
        return sendInternal(content,sink);
    }
    private Exchange sendInternal(String content,java.util.function.Consumer<StreamEvent> sink) {
        var recent=db.query("SELECT * FROM chat_message ORDER BY id DESC LIMIT 10",mapper());
        Collections.reverse(recent);
        var history=recent.stream().map(m->new ChatContracts.Message(ChatContracts.Role.valueOf(m.role.toUpperCase(Locale.ROOT)),
            m.content.length()>4000?m.content.substring(0,4000):m.content)).toList();
        var user=insert("user",content); var state=settings.read();
        // The four-column table stores text only; failed calls leave the question without a fake answer.
        if(sink!=null) sink.accept(new StreamEvent("user",user));
        var request=new ChatContracts.Request(content,history,state.historyStart(),state.confirmedThrough()!=null);
        var answer=sink==null ? chat.chat(request,state.confirmedThrough(),null,ignored -> {}) : chat.chat(request,state.confirmedThrough(),
            text -> sink.accept(new StreamEvent("delta",java.util.Map.of("text",text))),
            status -> sink.accept(new StreamEvent("status",java.util.Map.of("text",status))));
        return new Exchange(answer.status(),user,insert("assistant",answer.answer()),answer);
    }
}
