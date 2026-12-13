package com.tradepulse.tradepulse.controller;

import com.tradepulse.tradepulse.dto.AnalyticsSummaryResponse;
import com.tradepulse.tradepulse.dto.LeaderboardEntry;
import com.tradepulse.tradepulse.service.AnalyticsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/analytics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/leaderboard")
    public List<LeaderboardEntry> getLeaderboard() {
        return analyticsService.getLeaderboard();
    }

    @GetMapping("/summary")
    public AnalyticsSummaryResponse getSummary(Principal principal) {
        return analyticsService.getSummary(principal.getName());
    }
}
