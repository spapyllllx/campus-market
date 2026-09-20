package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.ProductCondition;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.TradeMethod;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 商品实体 —— 表 product。
 *
 * <p>商品是整个系统的核心，状态流转见 ProductStatus 注释。
 * 审核通过但尚未上架的瞬时态为 APPROVED，公开市场只查 ON_SALE / TRADING。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product")
public class Product extends BaseEntity {

    /** 卖家（发布人）ID */
    private Long userId;

    private Long categoryId;

    private String title;

    private String description;

    /** 售价，DECIMAL(10,2)，禁止用 double */
    private BigDecimal price;

    /** 原价，可空 */
    private BigDecimal originalPrice;

    /** 成色 */
    private ProductCondition conditionLevel;

    /** 交易方式 */
    private TradeMethod tradeMethod;

    /** 交易地点，面交时填写 */
    private String tradeLocation;

    /** 主图URL */
    private String coverImage;

    /** 商品状态 */
    private ProductStatus status;

    /** 审核拒绝原因 */
    private String rejectReason;

    private Integer viewCount;

    private Integer favoriteCount;

    /** 最近一次审核完成时间 */
    private LocalDateTime auditTime;

    /** 上架时间（进入公开市场） */
    private LocalDateTime publishTime;

    @TableLogic
    private Integer deleted;
}
