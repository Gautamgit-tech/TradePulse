package com.tradepulse.tradepulse.controller;

import com.tradepulse.tradepulse.dto.WatchlistUpdateRequest;
import com.tradepulse.tradepulse.model.Watchlist;
import com.tradepulse.tradepulse.security.DemoIdentity;
import com.tradepulse.tradepulse.service.WatchlistService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

@RestController
@RequestMapping("/api/v1/watchlist")
public class WatchlistController {

    private final WatchlistService watchlistService;

    public WatchlistController(WatchlistService watchlistService) {
        this.watchlistService = watchlistService;
    }

    @GetMapping
    public Watchlist getWatchlist(Principal principal) {
        return watchlistService.getForUser(DemoIdentity.fromPrincipal(principal));
    }

    @PutMapping
    public Watchlist updateWatchlist(@Valid @RequestBody WatchlistUpdateRequest request, Principal principal) {
        return watchlistService.updateForUser(DemoIdentity.fromPrincipal(principal), request.symbols());
    }
}
