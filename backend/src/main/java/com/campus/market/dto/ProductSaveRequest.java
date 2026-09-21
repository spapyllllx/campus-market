package com.campus.market.dto;

import com.campus.market.enums.ProductCondition;
import com.campus.market.enums.TradeMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 商品创建 / 修改入参 —— P3 基础骨架版。
 *
 * <p>P3 边界（与任务书一致）：
 * <ul>
 *   <li>图片：只留 coverImage 一个 URL 字段占位，真正的图片上传与相册管理在 P4；</li>
 *   <li>审核：P3 创建的商品一律落为 DRAFT 草稿，不进入审核链路；
 *       「提交审核 → AI 审核」在 P7/P8 实装；</li>
 *   <li>分类：categoryId 必填，且必须是存在且启用的分类（发布商品可选分类是 P3 完成标准）。</li>
 * </ul>
 */
@Data
public class ProductSaveRequest {

    @NotNull(message = "商品分类不能为空")
    private Long categoryId;

    @NotBlank(message = "商品名称不能为空")
    @Size(max = 100, message = "商品名称不能超过 100 个字符")
    private String title;

    @Size(max = 2000, message = "商品描述不能超过 2000 个字符")
    private String description;

    @NotNull(message = "商品价格不能为空")
    @DecimalMin(value = "0.00", message = "价格不能为负数")
    @Digits(integer = 8, fraction = 2, message = "价格最多 8 位整数、2 位小数")
    private BigDecimal price;

    /** 原价，可空。填写时同样不允许负数 */
    @DecimalMin(value = "0.00", message = "原价不能为负数")
    @Digits(integer = 8, fraction = 2, message = "原价最多 8 位整数、2 位小数")
    private BigDecimal originalPrice;

    @NotNull(message = "商品成色不能为空")
    private ProductCondition conditionLevel;

    @NotNull(message = "交易方式不能为空")
    private TradeMethod tradeMethod;

    /** 面交时的交易地点，可空 */
    @Size(max = 100, message = "交易地点不能超过 100 个字符")
    private String tradeLocation;

    /** 主图 URL，P4 接入真实上传前的占位字段 */
    @Size(max = 255, message = "主图地址不能超过 255 个字符")
    private String coverImage;
}
