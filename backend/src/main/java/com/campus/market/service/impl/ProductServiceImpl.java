package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.ProductSaveRequest;
import com.campus.market.dto.ProductVO;
import com.campus.market.entity.Category;
import com.campus.market.entity.Product;
import com.campus.market.entity.User;
import com.campus.market.enums.CategoryStatus;
import com.campus.market.enums.ProductStatus;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 商品基础服务实现 —— P3 骨架。
 *
 * <p>权限与一致性落点（总指令第二十五、四十三条）：
 * <ul>
 *   <li>归属校验一律 {@link SecurityUtils#requireOwner} —— 管理员天然放行，本人之外一律 403；</li>
 *   <li>状态保护：TRADING / SOLD 的商品禁止编辑与删除（交易记录必须可追溯）；</li>
 *   <li>分类校验：发布 / 改分类时，分类必须存在且启用；已停用分类里的存量商品
 *       编辑其他字段时不受影响（只有"换到该分类"或"新建商品选该分类"才被拦）。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    private final ProductMapper productMapper;
    private final CategoryMapper categoryMapper;
    private final UserMapper userMapper;

    // ------------------------------------------------------------------ 写操作

    @Override
    @Transactional
    public ProductVO create(ProductSaveRequest request) {
        Category category = requireUsableCategory(request.getCategoryId());

        Product product = new Product();
        applyRequest(product, request);
        product.setUserId(SecurityUtils.getCurrentUserId());
        // P3 明确行为：发布即草稿。审核流转（DRAFT → PENDING_REVIEW → AI 审核）在 P7/P8 实装
        product.setStatus(ProductStatus.DRAFT);

        productMapper.insert(product);
        log.info("[product] 用户 {} 发布商品 id={} title={} category={}(草稿)",
                product.getUserId(), product.getId(), product.getTitle(), category.getName());

        ProductVO vo = ProductVO.from(product);
        vo.setCategoryName(category.getName());
        return vo;
    }

    @Override
    @Transactional
    public ProductVO update(Long id, ProductSaveRequest request) {
        Product product = requireOwnedProduct(id);
        requireEditableStatus(product);

        Category category = requireUsableCategory(request.getCategoryId());
        applyRequest(product, request);

        productMapper.updateById(product);
        log.info("[product] 用户 {} 修改商品 id={} status={}", SecurityUtils.getCurrentUserId(), id, product.getStatus());

        ProductVO vo = ProductVO.from(product);
        vo.setCategoryName(category.getName());
        return vo;
    }

    @Override
    @Transactional
    public void delete(Long id) {
        Product product = requireOwnedProduct(id);
        requireEditableStatus(product);

        productMapper.deleteById(id);
        log.info("[product] 用户 {} 删除商品 id={} title={}",
                SecurityUtils.getCurrentUserId(), id, product.getTitle());
    }

    // ------------------------------------------------------------------ 查询

    @Override
    public PageResult<ProductVO> listMy(PageQuery pageQuery, ProductStatus status) {
        Long userId = SecurityUtils.getCurrentUserId();

        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>()
                .eq(Product::getUserId, userId)
                .eq(status != null, Product::getStatus, status)
                .orderByDesc(Product::getUpdateTime);

        Page<Product> page = productMapper.selectPage(
                new Page<>(pageQuery.getPageNum(), pageQuery.getPageSize()), wrapper);

        Map<Long, String> categoryNames = loadCategoryNames(
                page.getRecords().stream().map(Product::getCategoryId).toList());

        return PageResult.of(page, product -> {
            ProductVO vo = ProductVO.from(product);
            vo.setCategoryName(categoryNames.get(product.getCategoryId()));
            return vo;
        });
    }

    @Override
    public ProductVO getDetail(Long id) {
        Product product = productMapper.selectById(id);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }
        // P3 骨架规则：仅本人或管理员可见；公开可见性（在售商品任何人可看）随 P5 实装
        SecurityUtils.requireOwner(product.getUserId());

        ProductVO vo = ProductVO.from(product);
        vo.setCategoryName(loadCategoryNames(List.of(product.getCategoryId())).get(product.getCategoryId()));
        User seller = userMapper.selectById(product.getUserId());
        if (seller != null) {
            vo.setSellerNickname(seller.getNickname());
        }
        return vo;
    }

    // ------------------------------------------------------------------ 内部工具

    /** 分类必须存在且启用（发布 / 换分类场景）。存量商品挂在已停用分类下不影响其编辑其他字段 */
    private Category requireUsableCategory(Long categoryId) {
        Category category = categoryMapper.selectById(categoryId);
        if (category == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "所选分类不存在或已被删除");
        }
        if (category.getStatus() != CategoryStatus.ENABLED) {
            throw new BusinessException(ResultCode.CONFLICT, "所选分类已停用，请重新选择分类");
        }
        return category;
    }

    /** 取自己的商品（不存在 404；非本人 403 —— 管理员天然放行） */
    private Product requireOwnedProduct(Long id) {
        Product product = productMapper.selectById(id);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }
        SecurityUtils.requireOwner(product.getUserId());
        return product;
    }

    /** 交易中 / 已售出的商品禁止编辑与删除（交易记录可追溯，总指令第四十三条） */
    private void requireEditableStatus(Product product) {
        if (product.getStatus() == ProductStatus.TRADING || product.getStatus() == ProductStatus.SOLD) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "商品当前状态为「" + product.getStatus().getLabel() + "」，不允许编辑或删除");
        }
    }

    private void applyRequest(Product product, ProductSaveRequest request) {
        product.setCategoryId(request.getCategoryId());
        product.setTitle(request.getTitle());
        product.setDescription(request.getDescription());
        product.setPrice(request.getPrice());
        product.setOriginalPrice(request.getOriginalPrice());
        product.setConditionLevel(request.getConditionLevel());
        product.setTradeMethod(request.getTradeMethod());
        product.setTradeLocation(request.getTradeLocation());
        product.setCoverImage(request.getCoverImage());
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
