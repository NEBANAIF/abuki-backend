package com.company.erp.transfer.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** What the receiving branch counted: one entry per transfer item (itemId), never more than was sent. */
public record CountTransferRequest(
        @NotEmpty @Valid List<Item> items,
        @Size(max = 400) String note
) {
    public record Item(@NotNull UUID itemId, @NotNull @Min(0) Integer countedQuantity) {
    }
}
