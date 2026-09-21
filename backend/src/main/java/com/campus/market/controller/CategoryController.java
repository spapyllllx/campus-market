package com.campus.market.controller;

import com.campus.market.common.Result;
import com.campus.market.dto.CategoryVO;
import com.campus.market.service.CategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 公开分类接口 —— P3。
 *
 * <p>「分类列表（公开）」：游客浏览市场、按分类筛选、发布商品选分类都从这里取数据。
 * 只返回启用分类；写操作全部在 {@link AdminCategoryController}（读写分离）。
 *
 * <p>本控制器全部路径在 SecurityConfig 白名单中按 GET 放行（无需登录）。
 */
@RestController
@RequestMapping("/categories")
@RequiredArgsConstructor
public class CategoryController {

    private final CategoryService categoryService;

    /**
     * 公开分类树（只含启用分类，按 sortOrder 排序）。
     *
     * <p>停用一级分类连同其子分类不会出现 —— 父级停用即整组下线。
     */
    @GetMapping("/tree")
    public Result<List<CategoryVO>> tree() {
        return Result.ok(categoryService.listEnabledTree());
    }
}
