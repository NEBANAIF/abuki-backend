package com.company.erp.inventory.dto;

import java.util.List;

/**
 * One PAGE of the Stock Overview. {@code branches} (the columns) is always the full list of branches the caller can
 * see; {@code rows} is only the products of the requested page. The paging fields have the same names as
 * PageResponse, so the frontend's Pagination component works unchanged.
 */
public record StockOverviewResponse(
        List<BranchColumn> branches,
        List<StockOverviewRow> rows,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean last
) {
}
