package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.AdminProductOffShelfRequest;
import com.campus.market.dto.AdminProductQuery;
import com.campus.market.dto.AdminProductVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.AdminProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员 - 商品管理（2026-11-19 新增板块，spapy 截图反馈）。
 *
 * <p>两个接口：
 * <ol>
 *   <li>{@code GET /api/admin/products} —— 全量商品列表（关键词/状态/类型/发布者过滤）；
 *       补的洞：此前一个**已上架**的问题商品在后台没有任何入口能看到、能处置；</li>
 *   <li>{@code POST /api/admin/products/{id}/off-shelf} —— 违规下架（理由必填，
 *       会以「管理员下架：&lt;理由&gt;」展示给发布者）。</li>
 * </ol>
 *
 * <p><b>职责边界</b>：本控制器是商品管理，不是商品审核 —— 人工通过 / 拒绝
 * 仍走 {@link AdminAuditController}（状态流转唯一收口在审核链路）；
 * 两层权限防护与其它 Admin* 控制器完全同一模式。
 *
 * <p>路径形态自查（P5 路径变量陷阱）：{@code /admin/products} 与
 * {@code /admin/products/{id}/off-shelf} 分别是零段与"单段+字面量"，无互相遮蔽问题。
 */
@RestController
@RequestMapping("/admin/products")
@RequiredArgsConstructor
public class AdminProductController {

    private final AdminProductService adminProductService;

    /** 全量商品列表（分页） */
    @GetMapping
    public Result<PageResult<AdminProductVO>> list(AdminProductQuery query) {
        SecurityUtils.requireAdmin();
        return Result.ok(adminProductService.listProducts(query));
    }

    /** 违规下架（理由必填，展示给发布者） */
    @PostMapping("/{id}/off-shelf")
    public Result<AdminProductVO> offShelf(@PathVariable Long id,
                                           @Valid @RequestBody AdminProductOffShelfRequest request) {
        SecurityUtils.requireAdmin();
        return Result.ok("商品已下架",
                adminProductService.offShelf(id, request, SecurityUtils.getCurrentUserId()));
    }
}
