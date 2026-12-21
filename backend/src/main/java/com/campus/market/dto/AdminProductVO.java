package com.campus.market.dto;

import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ProductType;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 管理员 - 商品管理列表条目（2026-11-19 新增板块）。
 *
 * <p>与 {@link AdminAuditItemVO} 的区别：它面向**全量商品的管理视角**（含在售/交易中/已售出），
 * 不带 AI 审核结论；隐私口径一致 —— 卖家只给昵称与信誉分，不给手机号/学号（总指令第二十六条）。
 * 状态文案走 {@code ProductVO#statusLabelOf} 同一收口（求购帖显示「正在求购」）。
 */
@Data
public class AdminProductVO {

    private Long id;

    private String title;

    private String coverImage;

    private ProductType productType;

    private String productTypeLabel;

    private BigDecimal price;

    /** 价格语义：出售=售价 / 求购=期望价（与用户侧 ProductVO 同一口径） */
    private String priceLabel;

    private String categoryName;

    private ProductStatus status;

    private String statusLabel;

    /** 拒绝原因 / 管理员下架说明（展示给发布者看为什么商品不可见） */
    private String rejectReason;

    private Integer viewCount;

    private Integer favoriteCount;

    private Long sellerId;

    private String sellerNickname;

    private Integer sellerCreditScore;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
