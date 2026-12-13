package com.tradepulse.tradepulse.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

@Document(collection = "watchlists")
@CompoundIndex(name = "user_watchlist_unique", def = "{'userId': 1}", unique = true)
public class Watchlist {

    @Id
    private String id;
    private String userId;
    private List<String> symbols = new ArrayList<>();

    public Watchlist() {
    }

    public Watchlist(String userId, List<String> symbols) {
        this.userId = userId;
        this.symbols = new ArrayList<>(symbols);
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public List<String> getSymbols() {
        return List.copyOf(symbols);
    }

    public void setSymbols(List<String> symbols) {
        this.symbols = new ArrayList<>(symbols);
    }
}
