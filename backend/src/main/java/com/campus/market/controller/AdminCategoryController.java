package com.campus.market.controller;

import com.campus.market.common.Result;
import com.campus.market.dto.CategorySaveRequest;
import com.campus.market.dto.CategoryVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.CategoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理员 - 分类管理 —— P3。
 *
 * <p>两层权限防护与 {@link AdminUserController} 相同：
 * 路径级 {@code /admin/** → hasRole(ADMIN)} + 方法级 {@link SecurityUtils#requireAdmin()} 兜底。
 *
 * <p>「分类列表（管理员）」返回全量树（含停用），供后台管理页展示；
 * 公开端走 {@code GET /categories/tree}（只含启用）。
 */
@RestController
@RequestMapping("/admin/categories")
@RequiredArgsConstructor
public class AdminCategoryController {

    private final CategoryService categoryService;

    /** 全量分类树（含停用分类），后台管理页用 */
    @GetMapping("/tree")
    public Result<List<CategoryVO>> tree() {
        SecurityUtils.requireAdmin();
        return Result.ok(categoryService.listAllTree());
    }

    /** 创建分类 */
    @PostMapping
    public Result<CategoryVO> create(@Valid @RequestBody CategorySaveRequest request) {
        SecurityUtils.requireAdmin();
        return Result.ok("分类创建成功", categoryService.create(request));
    }

    /** 修改分类（名称 / 编码 / 父分类 / 图标 / 排序 / 启停状态） */
    @PutMapping("/{id}")
    public Result<CategoryVO> update(@PathVariable Long id, @Valid @RequestBody CategorySaveRequest request) {
        SecurityUtils.requireAdmin();
        return Result.ok("分类修改成功", categoryService.update(id, request));
    }

    /** 删除分类（逻辑删除）。被子分类或商品引用时返回 409，提示改用停用 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        SecurityUtils.requireAdmin();
        categoryService.delete(id);
        return Result.ok("分类删除成功", null);
    }
}
