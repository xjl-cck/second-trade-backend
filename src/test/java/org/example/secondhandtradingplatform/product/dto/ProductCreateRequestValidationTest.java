package org.example.secondhandtradingplatform.product.dto;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductCreateRequestValidationTest {

    @Test
    void contactPhoneIsRequiredForProductsAndDrafts() {
        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            var validator = validatorFactory.getValidator();
            ProductCreateRequest request = new ProductCreateRequest();
            request.setCategoryId(1L);
            request.setTitle("教材");
            request.setPrice(BigDecimal.ONE);
            request.setDescription("九成新教材");

            assertFalse(validator.validate(request).isEmpty());
            request.setDraft(true);
            assertFalse(validator.validate(request).isEmpty());
            request.setContactPhone("13800138000");
            assertTrue(validator.validate(request).isEmpty());
            request.setContactPhone("123");
            assertFalse(validator.validate(request).isEmpty());
        }
    }

    @Test
    void descriptionIsRequiredForProductsAndDrafts() {
        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            var validator = validatorFactory.getValidator();
            ProductCreateRequest request = new ProductCreateRequest();
            request.setCategoryId(1L);
            request.setTitle("教材");
            request.setPrice(BigDecimal.ONE);
            request.setContactPhone("13800138000");

            assertFalse(validator.validate(request).isEmpty());
            request.setDraft(true);
            request.setDescription("   ");
            assertFalse(validator.validate(request).isEmpty());
            request.setDescription("九成新教材");
            assertTrue(validator.validate(request).isEmpty());
        }
    }
}
