package com.company.erp.pos;

import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Items bought next door and sold on the spot need not be registered products. To keep sales history, reports and stock
 * bookkeeping working unchanged, each distinct item NAME gets one hidden, inactive product (never listed in Inventory,
 * the POS search or any product list) that the sale and its one-off purchase are booked against.
 */
@Service
@RequiredArgsConstructor
public class OutsideItemService {

    private final ProductRepository productRepository;

    @Transactional
    public Product findOrCreate(String rawName) {
        String name = rawName == null ? "" : rawName.trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            throw new BusinessRuleViolationException("Enter the item name");
        }
        if (name.length() > 200) {
            name = name.substring(0, 200);
        }
        final String finalName = name;
        return productRepository.findFirstByOutsideItemTrueAndNameIgnoreCase(finalName).orElseGet(() -> create(finalName));
    }

    private Product create(String name) {
        Product product = new Product();
        product.setName(name);
        product.setSku(newSku());
        product.setUnit("pcs");
        product.setReorderLevel(0);
        product.setActive(false);        // hidden from every product list
        product.setOutsideItem(true);
        return productRepository.save(product);
    }

    private String newSku() {
        String sku;
        do {
            sku = "OUT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        } while (productRepository.findBySkuIgnoreCase(sku).isPresent());
        return sku;
    }
}
