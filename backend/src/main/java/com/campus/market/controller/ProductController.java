package com.campus.market.controller;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.ProductQuery;
import com.campus.market.dto.ProductSaveRequest;
import com.campus.market.dto.ProductStatusUpdateRequest;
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

import java.util.List;
import java.util.Map;

/**
 * 商品接口 —— 公开浏览（P5）+ 发布 / 我的商品 / 详情 / 编辑 / 删除 / 状态变更（P4）。
 *
 * <p>职责边界：
 * <ul>
 *   <li><b>公开只读</b>（P5，游客可访问，见 {@code SecurityConfig#PUBLIC_GET}）：
 *       {@code GET /products}（商品广场：搜索/筛选/排序/分页）、
 *       {@code GET /products/{id}}（详情，在售与交易中的商品任何人可看）；</li>
 *   <li><b>登录用户</b>（P4）：发布即待审核、编辑重审、下架/重新申请、删除、图片上传、
 *       以及 {@code /products/my} 系列的「我的商品」；</li>
 *   <li>图片上传单独放在 {@link ProductImageController}（multipart 与 JSON 混在一个类里可读性差）。</li>
 * </ul>
 *
 * <p><b>Controller 不判断"什么状态算公开"</b> —— 那是 {@code ProductService} 的职责
 * （总指令第二十九条：业务规则不散落在 Controller）。这里只负责把查询参数绑成对象、
 * 把结果套进统一返回结构；非法枚举值由 Spring 的类型转换失败 →
 * {@code MethodArgumentTypeMismatchException} → 400（见接口契约 7.9）。
 */
@RestController
@RequestMapping("/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    /**
     * <b>公开商品列表</b>（P5，游客可访问）—— 商品广场 / 搜索结果。
     *
     * <p>查询参数全部可选：
     * <pre>
     *   GET /api/products?pageNum=1&pageSize=12
     *       &amp;keyword=自行车&amp;categoryId=3&amp;minPrice=10&amp;maxPrice=500
     *       &amp;status=ON_SALE&amp;sort=PRICE_ASC
     * </pre>
     *
     * <p>返回的<b>永远只是公开商品池</b>（在售 / 交易中），
     * 待审核、AI审核中、审核拒绝、人工复核中、已下架、已售出都不会出现；
     * {@code status} 参数只能在这两个状态之间收窄，传别的值 → 400。
     */
    @GetMapping
    public Result<PageResult<ProductVO>> listPublic(ProductQuery query) {
        return Result.ok(productService.listPublic(query));
    }

    /** 发布商品（P4 行为：提交后进入「待审核」，不公开） */
    @PostMapping
    public Result<ProductVO> create(@Valid @RequestBody ProductSaveRequest request) {
        return Result.ok("商品已提交，正在等待平台审核", productService.create(request));
    }

    /**
     * 我的商品列表（分页，可按状态筛选）。
     *
     * <p>状态支持多值：{@code ?status=PENDING_REVIEW&status=AI_REVIEWING&status=MANUAL_REVIEW}
     * （Spring 把重复的同名参数绑定成 List）。不传即"全部"；单个状态照传，与 P3 兼容。
     * 之所以要支持多值，是因为「我的商品」页的"待审核"分组在业务上要同时涵盖
     * 待审核 / AI审核中 / 人工复核中三个状态。
     */
    @GetMapping("/my")
    public Result<PageResult<ProductVO>> my(PageQuery pageQuery,
                                            @RequestParam(required = false) List<ProductStatus> status) {
        return Result.ok(productService.listMy(pageQuery, status));
    }

    /** 我的商品按状态分组计数（「我的商品」页状态标签页徽标用） */
    @GetMapping("/my/stats")
    public Result<Map<ProductStatus, Long>> myStats() {
        return Result.ok(productService.countMyByStatus());
    }

    /**
     * 商品详情。
     *
     * <p><b>P5 起可见性随商品状态变化</b>（不再一律"仅本人或管理员"）：
     * 在售 / 交易中的商品<b>任何人可看，含未登录游客</b>；
     * 其余状态（待审核 / 审核拒绝 / 人工复核中 / 已售出 / 已下架…）仅本人与管理员可见
     * （游客 401、他人 403）。公开商品的非本人访问会让浏览量 +1。
     */
    @GetMapping("/{id}")
    public Result<ProductVO> detail(@PathVariable Long id) {
        return Result.ok(productService.getDetail(id));
    }

    /** 编辑商品（交易中 / 已售出不可编辑；编辑后重新进入待审核） */
    @PutMapping("/{id}")
    public Result<ProductVO> update(@PathVariable Long id, @Valid @RequestBody ProductSaveRequest request) {
        return Result.ok("商品修改成功，已重新提交审核", productService.update(id, request));
    }

    /** 变更商品状态（P4：下架 / 重新申请上架） */
    @PutMapping("/{id}/status")
    public Result<ProductVO> changeStatus(@PathVariable Long id,
                                          @Valid @RequestBody ProductStatusUpdateRequest request) {
        ProductVO vo = productService.changeStatus(id, request);
        String message = request.getStatus() == ProductStatus.OFF_SHELF ? "商品已下架" : "商品已重新提交审核";
        return Result.ok(message, vo);
    }

    /** 删除商品（逻辑删除；在售须先下架；交易中 / 已售出不可删除） */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        productService.delete(id);
        return Result.ok("商品已删除", null);
    }
}
