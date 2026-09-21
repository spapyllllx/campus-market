package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.CategorySaveRequest;
import com.campus.market.dto.CategoryVO;
import com.campus.market.entity.Category;
import com.campus.market.enums.CategoryStatus;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.service.CategoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 商品分类服务实现 —— P3。
 *
 * <p>实现要点：
 * <ul>
 *   <li>树构建：全量一次 selectList 后内存组树（分类总量级为几十条，禁止循环查库）；
 *       树只从一级节点向下挂载，停用一级的子分类天然不会出现在公开树中；</li>
 *   <li>唯一性：code 全局唯一（<b>含已删记录</b>，与 DB 唯一索引 uk_category_code 同口径）；
 *       name 同级唯一（同 parent_id 下查重，自动过滤已删记录）——
 *       name 没有数据库唯一索引，这是"数据库零结构变化"前提下的服务层软约束，
 *       并发窗口极小，课程项目可接受，已在项目纪要登记该决策；</li>
 *   <li>两级结构：父分类必须是一级分类（parent_id = 0），不允许出现三级。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CategoryServiceImpl implements CategoryService {

    private static final long ROOT_PARENT_ID = 0L;

    private final CategoryMapper categoryMapper;
    private final ProductMapper productMapper;

    // ------------------------------------------------------------------ 查询

    @Override
    public List<CategoryVO> listEnabledTree() {
        return buildTree(categoryMapper.selectList(null), true);
    }

    @Override
    public List<CategoryVO> listAllTree() {
        return buildTree(categoryMapper.selectList(null), false);
    }

    /**
     * 全量列表 → 内存组树。
     *
     * <p>树只从"一级节点"（parent_id = 0）向下挂二级；挂载只会发生在
     * 出现在本列表里的一级节点上，因此 onlyEnabled 模式下，
     * 停用一级分类的子分类虽然参与了分组、但永远不会被挂载 ——
     * 「父级停用，子级从公开树消失」由结构天然保证，无需特判。
     */
    private List<CategoryVO> buildTree(List<Category> all, boolean onlyEnabled) {
        List<CategoryVO> nodes = all.stream()
                .filter(c -> !onlyEnabled || c.getStatus() == CategoryStatus.ENABLED)
                .map(CategoryVO::from)
                .sorted(Comparator.comparing(CategoryVO::getSortOrder, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(CategoryVO::getId))
                .toList();

        Map<Long, List<CategoryVO>> childrenByParent = nodes.stream()
                .filter(vo -> vo.getParentId() != null && vo.getParentId() != ROOT_PARENT_ID)
                .collect(Collectors.groupingBy(CategoryVO::getParentId));

        return nodes.stream()
                .filter(vo -> vo.getParentId() == null || vo.getParentId() == ROOT_PARENT_ID)
                .peek(vo -> vo.setChildren(childrenByParent.getOrDefault(vo.getId(), vo.getChildren())))
                .toList();
    }

    // ------------------------------------------------------------------ 写操作

    @Override
    @Transactional
    public CategoryVO create(CategorySaveRequest request) {
        validateCodeAndName(request, null);
        validateParent(request.getParentId(), null);

        Category category = new Category();
        applyRequest(category, request);
        // 允许在停用父分类下建子分类（先搭结构再启用的管理场景），但不允许挂在已删除父分类下
        category.setStatus(resolveStatus(request.getStatus(), CategoryStatus.ENABLED));

        categoryMapper.insert(category);
        log.info("[category] 管理员创建分类 id={} name={} parentId={}",
                category.getId(), category.getName(), category.getParentId());
        return CategoryVO.from(category);
    }

    @Override
    @Transactional
    public CategoryVO update(Long id, CategorySaveRequest request) {
        Category category = categoryMapper.selectById(id);
        if (category == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "分类不存在或已被删除");
        }

        validateCodeAndName(request, id);

        if (request.getParentId() != null && request.getParentId().equals(id)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "父分类不能是自己");
        }
        validateParent(request.getParentId(), id);

        applyRequest(category, request);
        CategoryStatus status = resolveStatus(request.getStatus(),
                category.getStatus() == null ? CategoryStatus.ENABLED : category.getStatus());
        category.setStatus(status);

        categoryMapper.updateById(category);
        log.info("[category] 管理员修改分类 id={} name={} status={}", id, category.getName(), category.getStatus());
        return CategoryVO.from(category);
    }

    @Override
    @Transactional
    public void delete(Long id) {
        Category category = categoryMapper.selectById(id);
        if (category == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "分类不存在或已被删除");
        }

        // 保护 1：存在未删除的子分类时不允许删，先处理子分类
        Long childCount = categoryMapper.selectCount(
                new LambdaQueryWrapper<Category>().eq(Category::getParentId, id));
        if (childCount != null && childCount > 0) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "该分类下存在 " + childCount + " 个子分类，请先删除或移动子分类");
        }

        // 保护 2：被任何商品引用（含已逻辑删除商品，保证历史数据可追溯）时不允许删，引导改用停用
        Long productCount = productMapper.countByCategoryIdIncludingDeleted(id);
        if (productCount != null && productCount > 0) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "该分类已被 " + productCount + " 件商品使用（含历史商品），不能删除；如需下线请改用「停用」");
        }

        categoryMapper.deleteById(id);
        log.info("[category] 管理员删除分类 id={} name={}", id, category.getName());
    }

    // ------------------------------------------------------------------ 校验与装配

    /** code 全局唯一（含已删，与 DB 唯一索引同口径）+ name 同级唯一（未删） */
    private void validateCodeAndName(CategorySaveRequest request, Long excludeId) {
        Category sameCode = categoryMapper.selectByCodeIncludingDeleted(request.getCode());
        if (sameCode != null && !sameCode.getId().equals(excludeId)) {
            throw new BusinessException(ResultCode.CONFLICT, "分类编码已被使用：" + request.getCode());
        }

        Long nameCount = categoryMapper.selectCount(
                new LambdaQueryWrapper<Category>()
                        .eq(Category::getName, request.getName())
                        .eq(Category::getParentId, request.getParentId() == null ? ROOT_PARENT_ID : request.getParentId())
                        .ne(excludeId != null, Category::getId, excludeId));
        if (nameCount != null && nameCount > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "同级下已存在同名分类：" + request.getName());
        }
    }

    /**
     * 校验父分类合法性：
     * parentId = 0（或 null）→ 一级分类，合法；
     * 否则父分类必须存在，且必须本身是一级分类（严格两级，禁止三级）。
     */
    private void validateParent(Long parentId, Long excludeId) {
        if (parentId == null || parentId == ROOT_PARENT_ID) {
            return;
        }
        if (parentId.equals(excludeId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "父分类不能是自己");
        }
        Category parent = categoryMapper.selectById(parentId);
        if (parent == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "父分类不存在或已被删除");
        }
        if (parent.getParentId() != null && parent.getParentId() != ROOT_PARENT_ID) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "只支持两级分类，父分类必须是一级分类");
        }
    }

    private void applyRequest(Category category, CategorySaveRequest request) {
        category.setName(request.getName());
        category.setCode(request.getCode());
        category.setParentId(request.getParentId() == null ? ROOT_PARENT_ID : request.getParentId());
        category.setIcon(request.getIcon());
        category.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());
    }

    /** status 入参合法性校验 + 默认值 */
    private CategoryStatus resolveStatus(String status, CategoryStatus defaultStatus) {
        if (status == null || status.isBlank()) {
            return defaultStatus == null ? CategoryStatus.ENABLED : defaultStatus;
        }
        try {
            return CategoryStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "分类状态只能是 ENABLED / DISABLED");
        }
    }
}
