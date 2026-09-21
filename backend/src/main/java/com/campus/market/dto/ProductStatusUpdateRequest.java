package com.campus.market.dto;

import com.campus.market.enums.ProductStatus;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 商品状态变更入参 —— {@code PUT /products/{id}/status}。
 *
 * <p>P4 只开放两个用户可自主完成的流转（其余流转属于审核链路，P7 起才有）：
 * <pre>
 *   ON_SALE   → OFF_SHELF        下架（卖家主动下架自己的在售商品）
 *   OFF_SHELF → PENDING_REVIEW   重新申请上架（须重新过审，不允许直接回到 ON_SALE）
 * </pre>
 * 其余目标状态一律 400 —— 尤其<b>不允许把 PENDING_REVIEW 直接改成 ON_SALE</b>，
 * 那等于绕过了整套审核机制（总指令第四十三条：审核未通过的商品不能公开交易）。
 */
@Data
public class ProductStatusUpdateRequest {

    /** 目标状态（枚举直接绑定，非法值由全局异常处理器转 400） */
    @NotNull(message = "目标状态不能为空")
    private ProductStatus status;
}
