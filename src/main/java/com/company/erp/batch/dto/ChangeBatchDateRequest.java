package com.company.erp.batch.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record ChangeBatchDateRequest(@NotNull LocalDate date) {
}
