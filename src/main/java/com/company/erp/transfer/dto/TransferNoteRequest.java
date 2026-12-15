package com.company.erp.transfer.dto;

import jakarta.validation.constraints.Size;

/** The optional note that goes with the sender's confirmation or the admin's approval. */
public record TransferNoteRequest(@Size(max = 400) String note) {
}
