package com.campus.market.dto;

import com.campus.market.entity.Product;
import com.campus.market.enums.ProductCondition;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ProductType;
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

    /**
     * 发布类型：SALE-出售 / WANT-求购（2026-11-19 求购广场新增）。
     *
     * <p>与 {@link #productTypeLabel} / {@link #priceLabel} 一起下发，
     * 前端据此决定角标、价格前缀与动作文案，<b>不自行按类型拼中文</b>
     * （与"状态一律成对返回枚举与中文"同一条纪律）。
     */
    private ProductType productType;

    /** 类型中文：出售 / 求购 */
    private String productTypeLabel;

    /** 价格语义：售价（SALE） / 期望价（WANT）—— 前端直接拼在金额前，不自行判断类型 */
    private String priceLabel;

    /** 发布者在本类型下的角色名：卖家（SALE） / 需求方（WANT） */
    private String publisherRoleLabel;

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

    /**
     * 当前登录用户是否已收藏（<b>仅详情接口填充</b>，P6 新增）。
     *
     * <p>前端的「收藏商品 / 已收藏」按钮态需要它；<b>游客恒为 {@code false}</b>
     * （而不是 null），前端不必判空。
     *
     * <p>为什么不只在详情里返回 {@code favoriteCount} 就够了：
     * 收藏数是"有多少人收藏"，按钮态是"我有没有收藏"，这是两个不同的问题 ——
     * 收藏数为 5 但其中没有我，按钮就应该是未收藏态。
     */
    private Boolean favorited = false;

    /**
     * 该商品当前不可交易的原因（<b>仅「我的收藏」列表填充</b>，P6 新增）。
     *
     * <p>「我的收藏」里商品后续下架 / 售出 / 退回审核时，条目保留不隐藏
     * （用户需要知道"为什么买不到"），由本字段给出中文原因，前端渲染成置灰卡片。
     * 可交易（在售）时为 {@code null}。
     *
     * <p>由后端给出而非前端按 status 自行拼文案，与「枚举成对返回」是同一条原则：
     * 状态文案只在一个地方维护（总指令第二十七条）。
     */
    private String unavailableReason;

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
        // 历史数据（含测试里手工 new 出来的实体）可能没有类型 → 按 SALE 兜底，与数据库 DEFAULT 一致
        ProductType type = ProductType.defaultIfNull(product.getProductType());
        vo.setProductType(type);
        vo.setProductTypeLabel(type.getLabel());
        vo.setPriceLabel(type.priceLabel());
        vo.setPublisherRoleLabel(type.sellerRoleLabel());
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
        // 2026-11-19（spapy 截图反馈）：求购帖在售状态显示「正在求购」而非「在售」——
        // "在售"是出售语境的词，求购帖挂着它会让发布者与围观者都误解。
        // 状态枚举与流转关系不变，只按类型换展示文案（与 priceLabel / publisherRoleLabel 同一套口径）。
        vo.setStatusLabel(statusLabelOf(type, product.getStatus()));
        vo.setRejectReason(product.getRejectReason());
        vo.setViewCount(product.getViewCount());
        vo.setFavoriteCount(product.getFavoriteCount());
        vo.setCreateTime(product.getCreateTime());
        vo.setUpdateTime(product.getUpdateTime());
        return vo;
    }

    /**
     * 状态展示文案（按商品类型换词，2026-11-19 求购/需求广场新增）。
     *
     * <p>目前只有一处差异：求购帖的 {@code ON_SALE} 显示「正在求购」（出售语境的"在售"
     * 对需求帖是错词）。其余状态两类型共用同一文案；后续若要给求购的 SOLD/TRADING
     * 单独换词（如"已成交"），也收口在这一个方法里。</p>
     */
    public static String statusLabelOf(ProductType type, ProductStatus status) {
        if (status == null) {
            return null;
        }
        if (type == ProductType.WANT && status == ProductStatus.ON_SALE) {
            return "正在求购";
        }
        return status.getLabel();
    }
}
