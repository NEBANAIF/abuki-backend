package com.company.erp.pos;

import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutsideItemServiceTest {

    @Mock private ProductRepository productRepository;
    @InjectMocks private OutsideItemService service;

    @Test
    void aNewNameGetsAHiddenInactiveProduct() {
        when(productRepository.findFirstByOutsideItemTrueAndNameIgnoreCase("Camera")).thenReturn(Optional.empty());
        when(productRepository.findBySkuIgnoreCase(any())).thenReturn(Optional.empty());
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Product product = service.findOrCreate("  Camera ");

        assertThat(product.getName()).isEqualTo("Camera");
        assertThat(product.isOutsideItem()).isTrue();
        assertThat(product.isActive()).isFalse();           // never appears in a product list
        assertThat(product.getSku()).startsWith("OUT-");
    }

    @Test
    void theSameNameReusesTheSameHiddenProduct() {
        Product existing = new Product();
        existing.setName("Camera");
        when(productRepository.findFirstByOutsideItemTrueAndNameIgnoreCase("Camera")).thenReturn(Optional.of(existing));

        assertThat(service.findOrCreate("Camera")).isSameAs(existing);
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void aBlankNameIsRefused() {
        assertThatThrownBy(() -> service.findOrCreate("   "))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("item name");
    }
}
