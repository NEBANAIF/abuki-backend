package com.company.erp.transfer;

import com.company.erp.common.audit.BaseEntity;
import com.company.erp.product.Product;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * quantity is what was REQUESTED, fixed at creation. shippedQuantity is what the sending branch shipped (and took out of
 * its stock), receivedQuantity what the receiving branch counted (and added to its stock). discrepancyQuantity =
 * shipped - received, kept for audit. Which batches (and costs) the shipment came from is in `allocations`, filled when it
 * ships; this mirrors SaleItem/SaleBatchAllocation: the source-side deduction is FIFO consumption exactly like a sale.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "stock_transfer_items")
public class StockTransferItem extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id", nullable = false)
    private StockTransfer transfer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false)
    private Integer quantity;

    /** What the sending branch shipped (0..quantity); null until it ships. */
    @Column(name = "shipped_quantity")
    private Integer shippedQuantity;

    /** What the receiving branch counted (0..shipped); null until it receives. */
    @Column(name = "received_quantity")
    private Integer receivedQuantity;

    /** shipped - received, recorded when the receiving branch counts; never changed afterwards. */
    @Column(name = "discrepancy_quantity")
    private Integer discrepancyQuantity;

    @OneToMany(mappedBy = "transferItem", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<StockTransferAllocation> allocations = new ArrayList<>();

    public void addAllocation(StockTransferAllocation allocation) {
        allocation.setTransferItem(this);
        allocations.add(allocation);
    }
}
