package com.campus.market.dto;

import com.campus.market.entity.Product;
import com.campus.market.enums.ProductCondition;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.TradeMethod;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 商品视图对象 —— P3 基础骨架版，P5 补齐详情页需要的卖家信誉分。
 *
 * <p>联表补充字段：categoryName（列表与详情都要）、sellerNickname / sellerCreditScore（仅详情页）。
 *
 * <p>状态一律同时给 status（枚举原值）与 statusLabel（中文文案），
 * 前端禁止自行翻译枚举（总指令第二十七条）。
 */
@Data
public class ProductVO {

    private Long id;

    /** 卖家（发布人）ID，他人详情页跳转卖家主页用 */
    private Long userId;

    private Long categoryId;

    private String categoryName;

    private String title;

    private String description;

    private BigDecimal price;

    private BigDecimal originalPrice;

    private ProductCondition conditionLevel;

    private String conditionLabel;

    private TradeMethod tradeMethod;

    private String tradeMethodLabel;

    private String tradeLocation;

    private String coverImage;

    /**
     * 相册图片（详情接口填充；列表接口用 {@code coverImage} 即可，不联查避免 N+1）。
     * 恒为数组（无图时 {@code []}），前端不必判 null。
     */
    private java.util.List<ProductImageVO> images = new java.util.ArrayList<>();

    private ProductStatus status;

    private String statusLabel;

    private String rejectReason;

    private Integer viewCount;

    private Integer favoriteCount;

    /** 卖家昵称（详情联查） */
    private String sellerNickname;

    /**
     * 卖家信誉分（详情联查，来自 {@code user_credit}）—— P5 新增。
     *
     * <p>买家判断"要不要和这个人交易"的关键依据，属于公开信息
     * （与 {@code UserPublicVO#creditScore} 同一口径，不含手机号/邮箱等隐私字段）。
     * 卖家没有 {@code user_credit} 记录时为 {@code null}，前端显示 "-"。
     */
    private Integer sellerCreditScore;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** 实体 → VO（不填联表字段） */
    public static ProductVO from(Product product) {
        ProductVO vo = new ProductVO();
        vo.setId(product.getId());
        vo.setUserId(product.getUserId());
        vo.setCategoryId(product.getCategoryId());
        vo.setTitle(product.getTitle());
        vo.setDescription(product.getDescription());
        vo.setPrice(product.getPrice());
        vo.setOriginalPrice(product.getOriginalPrice());
        vo.setConditionLevel(product.getConditionLevel());
        vo.setConditionLabel(product.getConditionLevel() == null ? null : product.getConditionLevel().getLabel());
        vo.setTradeMethod(product.getTradeMethod());
        vo.setTradeMethodLabel(product.getTradeMethod() == null ? null : product.getTradeMethod().getLabel());
        vo.setTradeLocation(product.getTradeLocation());
        vo.setCoverImage(product.getCoverImage());
        vo.setStatus(product.getStatus());
        vo.setStatusLabel(product.getStatus() == null ? null : product.getStatus().getLabel());
        vo.setRejectReason(product.getRejectReason());
        vo.setViewCount(product.getViewCount());
        vo.setFavoriteCount(product.getFavoriteCount());
        vo.setCreateTime(product.getCreateTime());
        vo.setUpdateTime(product.getUpdateTime());
        return vo;
    }
}
