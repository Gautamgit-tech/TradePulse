package com.tradepulse.tradepulse.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record WatchlistUpdateRequest(
        @NotNull @Size(max = 50) List<String> symbols) {
}
