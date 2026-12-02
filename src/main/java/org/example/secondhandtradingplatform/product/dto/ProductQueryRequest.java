package org.example.secondhandtradingplatform.product.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ProductQueryRequest {

    private Long categoryId;
    private String keyword;
    private BigDecimal minPrice;
    private BigDecimal maxPrice;
    /**
     * latest = 最新, oldest = 最早, hot = 最热,
     * price_asc / price_desc = 价格升序 / 降序
     */
    private String sortType;
    private Integer status;
    private Long sellerId;

    @Min(value = 1, message = "不能小于1")
    private Integer pageNo = 1;

    @Min(value = 1, message = "不能小于1")
    @Max(value = 50, message = "不能大于50")
    private Integer pageSize = 10;
}
