package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.market.common.PageResult;
import com.campus.market.dto.AdminProductOffShelfRequest;
import com.campus.market.dto.AdminProductQuery;
import com.campus.market.dto.AdminProductVO;
import com.campus.market.entity.Category;
import com.campus.market.entity.Product;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ProductType;
import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.AdminProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 管理员 - 商品管理实现（2026-11-19 新增板块）。
 *
 * <p>两条实现纪律：
 * <ol>
 *   <li><b>列表零写操作</b>，全部走聚合/分页查询（与 {@link AdminStatsServiceImpl} 同口径）；</li>
 *   <li><b>下架走唯一状态流转收口</b>：行锁（{@code selectByIdForUpdate}）+
 *       {@code ProductStatus#isLegalTransition} 真值表，不自创状态机分支；
 *       只允许 {@code ON_SALE → OFF_SHELF} —— 交易中的商品涉及进行中的交易，不允许后台一键摘除；
 *       审核链路中的商品（PENDING_REVIEW / MANUAL_REVIEW / REJECTED）归审核工作台管。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminProductServiceImpl implements AdminProductService {

    private static final String LIKE_ESCAPE_CHARS = "\\%_";

    private final ProductMapper productMapper;
    private final CategoryMapper categoryMapper;
    private final UserMapper userMapper;
    private final UserCreditMapper userCreditMapper;

    @Override
    public PageResult<AdminProductVO> listProducts(AdminProductQuery query) {
        SecurityUtils.requireAdmin();
        String keyword = normalizeText(query.getKeyword());

        Page<Product> page = productMapper.selectPage(
                new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<Product>()
                        .like(keyword != null, Product::getTitle, keyword == null ? "" : escapeLike(keyword))
                        .eq(query.getStatus() != null, Product::getStatus, query.getStatus())
                        .eq(query.getType() != null, Product::getProductType, query.getType())
                        .eq(query.getUserId() != null, Product::getUserId, query.getUserId())
                        .orderByDesc(Product::getCreateTime)
                        .orderByDesc(Product::getId));

        List<AdminProductVO> items = assemble(page.getRecords());
        return new PageResult<>(items, page.getTotal(), page.getCurrent(), page.getSize());
    }

    @Override
    @Transactional
    public AdminProductVO offShelf(Long productId, AdminProductOffShelfRequest request, Long adminId) {
        SecurityUtils.requireAdmin();
        String reason = normalizeText(request == null ? null : request.getReason());
        if (reason == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "下架理由不能为空");                   // 400
        }

        // 行锁：与 TradeServiceImpl 同一套并发纪律，防止下架与用户编辑/交易确认并发踩踏
        Product product = productMapper.selectByIdForUpdate(productId);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");            // 410
        }
        ProductStatus status = product.getStatus();
        if (status == ProductStatus.OFF_SHELF) {
            throw new BusinessException(ResultCode.CONFLICT, "该商品已经是下架状态，无需重复操作");     // 409
        }
        if (status == ProductStatus.TRADING) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "该商品正在交易中，涉及进行中的交易，不能直接下架；请先通过交易管理处理该笔交易");  // 409
        }
        if (status != ProductStatus.ON_SALE) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "该商品当前状态为「" + status.getLabel() + "」，不在公开市场，请通过商品审核工作台处理"); // 409
        }
        if (!ProductStatus.isLegalTransition(status, ProductStatus.OFF_SHELF)) {
            // 真值表兜底（当前 ON_SALE→OFF_SHELF 必为 true，这行是防未来改真值表时静默破坏）
            throw new BusinessException(ResultCode.CONFLICT,
                    "商品状态「" + status.getLabel() + "」不允许下架");                                 // 409
        }

        product.setStatus(ProductStatus.OFF_SHELF);
        // 复用 reject_reason 列承载"管理员下架理由"：发布者在「我的发布」的拒绝原因列直接可见，
        // 不能无声无息摘掉别人的商品（字段名沿用历史列，语义在本模块内明确为"不可见原因"）
        product.setRejectReason("管理员下架：" + reason);
        productMapper.updateById(product);

        log.info("[admin-product] 管理员 {} 下架商品 {}（{}）：{}",
                adminId, productId, product.getTitle(), reason);
        return toVO(product);
    }

    // ------------------------------------------------------------------ 组装

    private List<AdminProductVO> assemble(List<Product> products) {
        if (products.isEmpty()) {
            return List.of();
        }
        Map<Long, String> categoryNames = loadCategoryNames(
                products.stream().map(Product::getCategoryId).filter(Objects::nonNull).distinct().toList());
        Map<Long, User> sellers = loadUsers(
                products.stream().map(Product::getUserId).filter(Objects::nonNull).distinct().toList());
        Map<Long, Integer> credits = loadCreditScores(
                products.stream().map(Product::getUserId).filter(Objects::nonNull).distinct().toList());

        List<AdminProductVO> items = new ArrayList<>(products.size());
        for (Product product : products) {
            AdminProductVO vo = toVO(product);
            vo.setCategoryName(categoryNames.get(product.getCategoryId()));
            vo.setSellerId(product.getUserId());
            User seller = sellers.get(product.getUserId());
            if (seller != null) {
                // 只给昵称：手机号 / 学号等隐私字段不进后台列表（总指令第二十六条）
                vo.setSellerNickname(seller.getNickname());
            }
            vo.setSellerCreditScore(credits.get(product.getUserId()));
            items.add(vo);
        }
        return items;
    }

    private AdminProductVO toVO(Product product) {
        AdminProductVO vo = new AdminProductVO();
        vo.setId(product.getId());
        vo.setTitle(product.getTitle());
        vo.setCoverImage(product.getCoverImage());
        ProductType type = ProductType.defaultIfNull(product.getProductType());
        vo.setProductType(type);
        vo.setProductTypeLabel(type.getLabel());
        vo.setPrice(product.getPrice());
        vo.setPriceLabel(type.priceLabel());
        // 状态文案与用户侧同一收口：求购帖显示「正在求购」（ProductVO#statusLabelOf）
        vo.setStatus(product.getStatus());
        vo.setStatusLabel(com.campus.market.dto.ProductVO.statusLabelOf(type, product.getStatus()));
        vo.setRejectReason(product.getRejectReason());
        vo.setViewCount(product.getViewCount());
        vo.setFavoriteCount(product.getFavoriteCount());
        vo.setCreateTime(product.getCreateTime());
        vo.setUpdateTime(product.getUpdateTime());
        return vo;
    }

    private Map<Long, String> loadCategoryNames(List<Long> categoryIds) {
        if (categoryIds.isEmpty()) {
            return Map.of();
        }
        return categoryMapper.selectList(new LambdaQueryWrapper<Category>().in(Category::getId, categoryIds))
                .stream().collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));
    }

    private Map<Long, User> loadUsers(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectList(new LambdaQueryWrapper<User>().in(User::getId, userIds))
                .stream().collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a));
    }

    private Map<Long, Integer> loadCreditScores(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return userCreditMapper.selectList(new LambdaQueryWrapper<UserCredit>()
                        .in(UserCredit::getUserId, userIds))
                .stream().collect(Collectors.toMap(UserCredit::getUserId, UserCredit::getCreditScore, (a, b) -> a));
    }

    private String normalizeText(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String escapeLike(String raw) {
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (LIKE_ESCAPE_CHARS.indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
