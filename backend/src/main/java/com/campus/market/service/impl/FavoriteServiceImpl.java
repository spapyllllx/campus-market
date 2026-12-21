package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.ProductVO;
import com.campus.market.entity.Category;
import com.campus.market.entity.Favorite;
import com.campus.market.entity.Product;
import com.campus.market.enums.ProductStatus;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.FavoriteMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.FavoriteService;
import com.campus.market.service.ProductService;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 收藏服务实现 —— P6。
 *
 * <p>本类有三个容易写错的地方，都留了注释与测试：
 * <ol>
 *   <li><b>幂等</b>：重复收藏不能报 500。服务层先查一次是常规路径，
 *       但并发双击时两次查询都会说"没收藏过"，随后插入必然撞唯一键
 *       （{@code uk_favorite_user_product}）—— 所以必须捕获 {@link DuplicateKeyException}
 *       并按"已收藏"成功返回。数据库唯一键在这里是<b>兜底而不是装饰</b>。</li>
 *   <li><b>冗余计数</b>：{@code product.favorite_count} 与 favorite 行的增删必须在<b>同一事务</b>内，
 *       且自增/自减走数据库原子 SQL（{@code favorite_count ± 1}），
 *       不能"读出来 ±1 再写回"—— 那在并发下必然丢更新（P5 浏览量用的是同一套做法）。</li>
 *   <li><b>回读路径</b>：写完后走 {@link ProductService#reloadDetail} 而不是对外详情接口，
 *       否则"点一下收藏"会把浏览量刷高，P5 专门为此把两条路径分开（关键决策 4）。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FavoriteServiceImpl implements FavoriteService {

    private final FavoriteMapper favoriteMapper;
    private final ProductMapper productMapper;
    private final CategoryMapper categoryMapper;

    /**
     * 回读商品详情用。
     *
     * <p>这里注入 {@link ProductService} 而不是重写一遍 VO 装配逻辑：
     * 详情装配含分类名、卖家昵称、信誉分、相册，
     * 复制一份迟早会出现"收藏接口返回的详情和详情接口返回的不一样"。
     */
    private final ProductService productService;
    /** 2026-11-18 起 TRADING 不再公开：active 交易参与方豁免的唯一裁决点 */
    private final TradeService tradeService;

    // ------------------------------------------------------------------ 收藏 / 取消收藏

    @Override
    @Transactional
    public ProductVO add(Long productId) {
        Long userId = SecurityUtils.getCurrentUserId();
        requireFavoriteTarget(productId, userId);

        if (isFavorited(userId, productId)) {
            // 常规幂等路径：已经收藏过，直接回读，计数不再 +1
            log.debug("[favorite] 用户 {} 重复收藏商品 {}，按已收藏处理（未新增行、未累加计数）", userId, productId);
            return productService.reloadDetail(productId);
        }

        Favorite favorite = new Favorite();
        favorite.setUserId(userId);
        favorite.setProductId(productId);
        try {
            favoriteMapper.insert(favorite);
        } catch (DuplicateKeyException e) {
            // 并发双击：两次"先查一次"都判定未收藏，随后插入撞 uk_favorite_user_product。
            // 这正是数据库唯一键存在的意义 —— 这里把它翻译成"已经收藏了"，而不是 500。
            log.info("[favorite] 用户 {} 收藏商品 {} 撞唯一键（并发重复收藏），按已收藏处理", userId, productId);
            return productService.reloadDetail(productId);
        }

        incrementFavoriteCount(productId);

        log.info("[favorite] 用户 {} 收藏商品 {}（收藏数 +1）", userId, productId);
        return productService.reloadDetail(productId);
    }

    @Override
    @Transactional
    public ProductVO remove(Long productId) {
        Long userId = SecurityUtils.getCurrentUserId();
        requireExistingProduct(productId);

        // 收藏行永远按「当前登录用户 + 商品」定位：路径上没有 favoriteId，
        // 「删除别人的收藏」这个操作在接口形状上就不可达。
        int deleted = favoriteMapper.delete(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getProductId, productId));

        if (deleted > 0) {
            decrementFavoriteCount(productId);
            log.info("[favorite] 用户 {} 取消收藏商品 {}（收藏数 -1）", userId, productId);
        } else {
            // 未收藏过：幂等返回成功，不去动计数（否则会把计数减成负数）
            log.debug("[favorite] 用户 {} 取消收藏商品 {}，原本未收藏（幂等）", userId, productId);
        }

        return productService.reloadDetail(productId);
    }

    // ------------------------------------------------------------------ 我的收藏

    @Override
    public PageResult<ProductVO> listMy(PageQuery pageQuery) {
        Long userId = SecurityUtils.getCurrentUserId();

        // 第一步：按收藏表分页取 productId。
        // 排序用 favorite.create_time（收藏时间），与 product.update_time 无关 ——
        // 用户期望的是"我最近收藏的排在前面"，不是"卖家最近改过的排在前面"。
        // 追加 favorite.id 兜底：同一秒收藏多件时（真实场景：连点几下）顺序才稳定。
        Page<Favorite> favoritePage = favoriteMapper.selectPage(
                new Page<>(pageQuery.getPageNum(), pageQuery.getPageSize()),
                new LambdaQueryWrapper<Favorite>()
                        .eq(Favorite::getUserId, userId)
                        .orderByDesc(Favorite::getCreateTime)
                        .orderByDesc(Favorite::getId));

        List<Long> productIds = favoritePage.getRecords().stream()
                .map(Favorite::getProductId)
                .toList();
        if (productIds.isEmpty()) {
            return new PageResult<>(List.of(), favoritePage.getTotal(),
                    favoritePage.getCurrent(), favoritePage.getSize());
        }

        // 第二步：批量查商品（一次 IN，避免 N+1）。
        // selectBatchIds 自带逻辑删除过滤：若商品已被卖家逻辑删除，这里查不到 ——
        // 正常情况下不会发生（删除商品时已同步清理收藏行），此处是兜底。
        Map<Long, Product> products = productMapper.selectBatchIds(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));
        Map<Long, String> categoryNames = loadCategoryNames(
                products.values().stream().map(Product::getCategoryId).toList());

        List<ProductVO> records = new ArrayList<>(productIds.size());
        for (Long productId : productIds) {
            Product product = products.get(productId);
            if (product == null) {
                log.warn("[favorite] 收藏的商品 {} 已不存在（可能是被删除后残留的收藏行），本次跳过", productId);
                continue;
            }
            ProductVO vo = ProductVO.from(product);
            vo.setCategoryName(categoryNames.get(product.getCategoryId()));
            // 非公开状态的条目保留展示（用户需要知道"为什么买不到"），并给出中文原因，
            // 前端据此渲染成置灰不可点击的卡片 —— 前端不需要自己翻译状态枚举。
            vo.setUnavailableReason(unavailableReason(product.getStatus()));
            records.add(vo);
        }

        // total 取收藏行总数（与库里真实收藏数一致）；商品被删的极端情况下会出现
        // "本页条数略少于 pageSize"，此时 upper 层的 total 仍然是对的。
        return new PageResult<>(records, favoritePage.getTotal(),
                favoritePage.getCurrent(), favoritePage.getSize());
    }

    // ------------------------------------------------------------------ 守卫

    /**
     * 收藏目标守卫（写操作专用）。
     *
     * <p>三条规则按顺序判：不存在 → 410；自己发布的 → 409；非公开状态 → 409。
     * 判据用 {@link ProductStatus#isPubliclyVisible()}，与公开市场列表 / 详情<b>同一套规则</b>。
     * 2026-11-18 起 TRADING 不再公开，但该商品进行中交易的买卖双方仍可收藏
     * （与详情可见性同一口径，参与方豁免由 {@code TradeService#isParticipantOfActiveTrade} 裁决）。
     */
    private Product requireFavoriteTarget(Long productId, Long userId) {
        Product product = requireExistingProduct(productId);

        if (Objects.equals(product.getUserId(), userId)) {
            throw new BusinessException(ResultCode.CONFLICT, "不能收藏自己发布的商品");
        }
        if (!product.getStatus().isPubliclyVisible()) {
            boolean tradingParticipant = product.getStatus() == ProductStatus.TRADING
                    && tradeService.isParticipantOfActiveTrade(productId, userId);
            if (!tradingParticipant) {
                throw new BusinessException(ResultCode.CONFLICT,
                        "该商品当前状态为「" + product.getStatus().getLabel() + "」，不可收藏");
            }
        }
        return product;
    }

    /** 商品必须存在；不存在 / 已逻辑删除 → 410（与 P4/P5 详情接口同口径） */
    private Product requireExistingProduct(Long productId) {
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }
        return product;
    }

    // ------------------------------------------------------------------ 计数与工具

    private boolean isFavorited(Long userId, Long productId) {
        return favoriteMapper.selectCount(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getProductId, productId)) > 0;
    }

    private void incrementFavoriteCount(Long productId) {
        productMapper.update(null, new LambdaUpdateWrapper<Product>()
                .eq(Product::getId, productId)
                .setSql("favorite_count = favorite_count + 1"));
    }

    /**
     * 计数 -1，但<b>永不低于 0</b>。
     *
     * <p>用 {@code CASE WHEN} 而不是直接 {@code - 1}：即使因为历史脏数据
     * （例如手改库、早于本阶段的测试残留）导致计数已经为 0，
     * 取消收藏也不会把它变成负数 —— 负数收藏数一旦出现在页面上就是个显眼的缺陷。
     */
    private void decrementFavoriteCount(Long productId) {
        productMapper.update(null, new LambdaUpdateWrapper<Product>()
                .eq(Product::getId, productId)
                .setSql("favorite_count = CASE WHEN favorite_count > 0 THEN favorite_count - 1 ELSE 0 END"));
    }

    /** 非公开商品在「我的收藏」里的不可交易原因；可交易（在售）返回 null */
    private String unavailableReason(ProductStatus status) {
        if (status == null) {
            return "该商品当前不可交易";
        }
        return switch (status) {
            case ON_SALE -> null;
            case TRADING -> "该商品正在交易中，暂时无法购买";
            case SOLD -> "该商品已售出";
            case OFF_SHELF -> "该商品已被卖家下架";
            case PENDING_REVIEW, AI_REVIEWING, APPROVED, MANUAL_REVIEW -> "该商品正在审核中，暂不可见";
            case REJECTED -> "该商品未通过平台审核";
            case DRAFT -> "该商品尚未发布";
        };
    }

    /** 批量查分类名（一次 IN 查询，避免 N+1） */
    private Map<Long, String> loadCategoryNames(List<Long> categoryIds) {
        List<Long> ids = categoryIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        return categoryMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));
    }
}
