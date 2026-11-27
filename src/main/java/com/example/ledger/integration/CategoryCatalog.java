package com.example.ledger.integration;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
public class CategoryCatalog {
    private final JdbcTemplate db;
    public CategoryCatalog(JdbcTemplate db) { this.db=db; }
    public record Category(String id, String name) {}
    @GetMapping("/api/categories") public List<Category> selectable() {
        return list().stream().filter(category -> !category.id().equals("OTHER")).toList();
    }
    public List<Category> list() {
        return db.query("SELECT id,name FROM category ORDER BY id", (rs,n)->new Category(rs.getString(1),rs.getString(2)));
    }
    public String name(String id) {
        return db.queryForObject("SELECT name FROM category WHERE id=?", String.class, id);
    }
}
