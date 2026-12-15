package com.company.erp.transfer;

import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import com.company.erp.common.dto.PageResponse;
import com.company.erp.security.BranchAccessService;
import com.company.erp.transfer.dto.CreateTransferRequest;
import com.company.erp.transfer.dto.ReceiveTransferRequest;
import com.company.erp.transfer.dto.RejectTransferRequest;
import com.company.erp.transfer.dto.ShipTransferRequest;
import com.company.erp.transfer.dto.TransferNoteRequest;
import com.company.erp.transfer.dto.TransferReportResponse;
import com.company.erp.transfer.dto.TransferResponse;
import com.company.erp.transfer.dto.TransferSummaryResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/transfers")
@RequiredArgsConstructor
public class StockTransferController {

    private final StockTransferService stockTransferService;

    @GetMapping
    @PreAuthorize("hasAnyAuthority('TRANSFER_REQUEST', 'TRANSFER_SHIP', 'TRANSFER_RECEIVE', 'TRANSFER_CONFIRM', 'TRANSFER_ADMIN_APPROVE', 'TRANSFER_VIEW')")
    public PageResponse<TransferSummaryResponse> search(
            @RequestParam(defaultValue = "ALL") BranchAccessService.BranchScope scope,
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) TransferStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            Pageable pageable) {
        return stockTransferService.search(scope, branchId, status, search, productId, from, to, pageable);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('TRANSFER_REQUEST', 'TRANSFER_SHIP', 'TRANSFER_RECEIVE', 'TRANSFER_CONFIRM', 'TRANSFER_ADMIN_APPROVE', 'TRANSFER_VIEW')")
    public TransferResponse get(@PathVariable UUID id) {
        return stockTransferService.get(id);
    }

    /** The short report of a transfer: requested / shipped / received / discrepancy, branches and final status. */
    @GetMapping("/{id}/report")
    @PreAuthorize("hasAnyAuthority('TRANSFER_REQUEST', 'TRANSFER_SHIP', 'TRANSFER_RECEIVE', 'TRANSFER_CONFIRM', 'TRANSFER_ADMIN_APPROVE', 'TRANSFER_VIEW')")
    public TransferReportResponse report(@PathVariable UUID id) {
        return stockTransferService.report(id);
    }

    /** 1. Branch B asks Branch A for stock. */
    @PostMapping
    @PreAuthorize("hasAuthority('TRANSFER_REQUEST')")
    @ResponseStatus(HttpStatus.CREATED)
    public TransferResponse create(@Valid @RequestBody CreateTransferRequest request) {
        return stockTransferService.create(request);
    }

    /** 2. Branch A ships: the shipped quantity leaves its stock. */
    @PostMapping("/{id}/ship")
    @PreAuthorize("hasAuthority('TRANSFER_SHIP')")
    public TransferResponse ship(@PathVariable UUID id, @Valid @RequestBody ShipTransferRequest request) {
        return stockTransferService.ship(id, request);
    }

    /** 3. Branch B records what actually arrived: that quantity is added to its stock. */
    @PostMapping("/{id}/receive")
    @PreAuthorize("hasAuthority('TRANSFER_RECEIVE')")
    public TransferResponse receive(@PathVariable UUID id, @Valid @RequestBody ReceiveTransferRequest request) {
        return stockTransferService.receive(id, request);
    }

    /** 4. Branch A reviews what was received and the discrepancy, and confirms. */
    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasAuthority('TRANSFER_CONFIRM')")
    public TransferResponse confirm(@PathVariable UUID id, @Valid @RequestBody(required = false) TransferNoteRequest request) {
        return stockTransferService.confirm(id, request == null ? null : request.note());
    }

    /** 5. An admin approves: the transfer is completed and locked. */
    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAuthority('TRANSFER_ADMIN_APPROVE')")
    public TransferResponse complete(@PathVariable UUID id, @Valid @RequestBody(required = false) TransferNoteRequest request) {
        return stockTransferService.complete(id, request == null ? null : request.note());
    }

    /** Branch A refuses a request (only while REQUESTED). */
    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('TRANSFER_SHIP')")
    public TransferResponse reject(@PathVariable UUID id, @Valid @RequestBody RejectTransferRequest request) {
        return stockTransferService.reject(id, request);
    }

    /** Branch B withdraws its request (only while REQUESTED). */
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('TRANSFER_REQUEST')")
    public TransferResponse cancel(@PathVariable UUID id) {
        return stockTransferService.cancel(id);
    }
}
