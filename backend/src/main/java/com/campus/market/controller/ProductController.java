package com.campus.market.controller;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.ProductSaveRequest;
import com.campus.market.dto.ProductVO;
import com.campus.market.enums.ProductStatus;
import com.campus.market.service.ProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商品基础接口 —— P3 骨架。
 *
 * <p>P3 范围：登录用户的草稿商品 CRUD（发布 / 我的商品 / 详情 / 编辑 / 删除）。
 * 公开市场列表与搜索（游客可见 + 复杂筛选）是 P5 的任务，届时再开公开 GET 接口；
 * 因此本控制器当前所有接口都需要登录。
 *
 * <p>状态入参用 {@link ProductStatus} 枚举直接绑定，非法值会被
 * {@code HttpMessageNotReadableException}/{@code ConversionFailedException} 转成 400。
 */
@RestController
@RequestMapping("/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    /** 发布商品（P3 行为：保存为草稿 DRAFT，不进审核） */
    @PostMapping
    public Result<ProductVO> create(@Valid @RequestBody ProductSaveRequest request) {
        return Result.ok("商品已保存为草稿（审核流程将在后续阶段开启）", productService.create(request));
    }

    /** 我的商品列表（分页，可按状态筛选） */
    @GetMapping("/my")
    public Result<PageResult<ProductVO>> my(PageQuery pageQuery,
                                            @RequestParam(required = false) ProductStatus status) {
        return Result.ok(productService.listMy(pageQuery, status));
    }

    /** 商品详情（P3 骨架：本人或管理员可见） */
    @GetMapping("/{id}")
    public Result<ProductVO> detail(@PathVariable Long id) {
        return Result.ok(productService.getDetail(id));
    }

    /** 编辑商品（交易中 / 已售出不可编辑） */
    @PutMapping("/{id}")
    public Result<ProductVO> update(@PathVariable Long id, @Valid @RequestBody ProductSaveRequest request) {
        return Result.ok("商品修改成功", productService.update(id, request));
    }

    /** 删除商品（逻辑删除；交易中 / 已售出不可删除） */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        productService.delete(id);
        return Result.ok("商品已删除", null);
    }
}
