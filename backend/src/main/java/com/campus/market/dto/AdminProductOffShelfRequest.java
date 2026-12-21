package com.campus.market.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理员 - 商品下架入参（2026-11-19 新增板块）。
 *
 * <p>理由必填：它会以「管理员下架：&lt;理由&gt;」的形式写进 {@code product.reject_reason}，
 * 发布者在「我的发布」里能看到商品为什么消失（拒绝原因列），不能无声无息地摘掉别人的商品。
 */
@Data
public class AdminProductOffShelfRequest {

    /** 下架理由（必填，≤255 字，会展示给发布者） */
    @NotBlank(message = "下架理由不能为空")
    @Size(max = 255, message = "下架理由不能超过 255 个字符")
    private String reason;
}
