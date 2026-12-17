package com.company.erp.sales.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record ChangeSaleDateRequest(@NotNull LocalDate date) {
}
