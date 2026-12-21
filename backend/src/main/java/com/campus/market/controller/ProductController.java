package com.campus.market.controller;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.AuditRecordVO;
import com.campus.market.dto.ProductQuery;
import com.campus.market.dto.ProductSaveRequest;
import com.campus.market.dto.ProductStatusUpdateRequest;
import com.campus.market.dto.ProductVO;
import com.campus.market.dto.WantRecommendVO;
import com.campus.market.enums.ProductStatus;
import com.campus.market.service.ProductAuditService;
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
 * 商品接口 —— 公开浏览（P5）+ 发布 / 我的商品 / 详情 / 编辑 / 删除 / 状态变更（P4）
 * + 审核留痕查询（P7）。
 *
 * <p>职责边界：
 * <ul>
 *   <li><b>公开只读</b>（P5，游客可访问，见 {@code SecurityConfig#PUBLIC_GET}）：
 *       {@code GET /products}（商品广场：搜索/筛选/排序/分页）、
 *       {@code GET /products/{id}}（详情，在售与交易中的商品任何人可看）；</li>
 *   <li><b>登录用户</b>（P4）：发布即送审（P7 起同步出结论）、编辑重审、下架/重新申请、删除、
 *       图片上传，以及 {@code /products/my} 系列的「我的商品」；</li>
 *   <li><b>登录用户</b>（P7）：{@code GET /products/{id}/audits} 查该商品的审核记录（<b>仅所有者</b>）；</li>
 *   <li>图片上传单独放在 {@link ProductImageController}（multipart 与 JSON 混在一个类里可读性差）。</li>
 * </ul>
 *
 * <p><b>Controller 不判断"什么状态算公开"、也不做审核判定</b> ——
 * 前者是 {@code ProductService} 的职责，后者是 {@code ProductAuditService} 的职责
 * （总指令第二十九条：业务规则不散落在 Controller）。这里只负责把查询参数绑成对象、
 * 把结果套进统一返回结构；唯一的"业务味道"是 {@link #auditOutcomeMessage}，
 * 它只把<b>已由后端定好的状态</b>翻成一句提示文案（展示层措辞，不含任何判断）。
 * 非法枚举值由 Spring 的类型转换失败 → {@code MethodArgumentTypeMismatchException} → 400（见接口契约 7.9）。
 */
@RestController
@RequestMapping("/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;
    private final ProductAuditService productAuditService;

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
     * <p>返回的<b>永远只是公开商品池</b>（2026-11-18 起只剩「在售」{@code ON_SALE}），
     * 待审核、AI审核中、审核拒绝、人工复核中、已下架、已售出、<b>交易中</b>都不会出现；
     * {@code status} 参数只能收窄到「在售」，传别的值 → 400。
     *
     * <p>「交易中」不再公开是迭代十一（确认即占用）的配套决策：卖家确认交易后商品归为
     * 双方的私域，只对属主、成交买家、管理员可见，其余人详情 404 —— 列表必须与详情同一口径，
     * 否则会出现"列表里点进去 404"的割裂。
     */
    @GetMapping
    public Result<PageResult<ProductVO>> listPublic(ProductQuery query) {
        return Result.ok(productService.listPublic(query));
    }

    /**
     * 发布商品。
     *
     * <p><b>P7 起发布即同步审核</b>：提交后在同一请求内跑一次审核器，
     * 返回的商品状态已经是<b>审核后的终态</b>（在售 / 审核拒绝 / 人工复核中），
     * 不再是"待审核"。因此这里的提示文案必须按<b>返回状态</b>生成，
     * 不能写死成"等待平台审核"（那会让用户以为商品还在排队，其实已经被拒或已上架）。
     */
    @PostMapping
    public Result<ProductVO> create(@Valid @RequestBody ProductSaveRequest request) {
        ProductVO vo = productService.create(request);
        return Result.ok(auditOutcomeMessage(vo), vo);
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
     * 求购推荐（2026-11-20 迭代十五，接口契约 §8.2.1）：我在售的求购帖 × 商品广场在售出售帖的匹配。
     * <p>需登录；两段路径，不会落入 {@code /{id}} 模板，也不在公开白名单 —— 落 {@code authenticated()}。
     */
    @GetMapping("/want-recommendations")
    public Result<List<WantRecommendVO>> wantRecommendations() {
        return Result.ok(productService.wantRecommendations());
    }

    /**
     * 商品详情。
     *
     * <p><b>P5 起可见性随商品状态变化</b>（不再一律"仅本人或管理员"）：
     * 「在售」商品<b>任何人可看，含未登录游客</b>（会让浏览量 +1）；
     * 「交易中」商品（2026-11-18 迭代十一起）<b>只对属主、成交买家、管理员可见</b>，
     * 其余登录用户与游客一律 <b>404</b> —— 用"资源不存在"而不是 403，
     * 是为了不向无关的人暴露"这件商品正在被别人交易"这一事实；
     * 其余状态（待审核 / 审核拒绝 / 人工复核中 / 已售出 / 已下架…）仍按归属判定
     * （游客 401、他人 403）。
     */
    @GetMapping("/{id}")
    public Result<ProductVO> detail(@PathVariable Long id) {
        return Result.ok(productService.getDetail(id));
    }

    /**
     * 编辑商品（交易中 / 已售出不可编辑）。
     *
     * <p><b>P7 起编辑即重审且同步出结论</b>：编辑会先把商品置回待审核，
     * 紧接着在同一事务内跑一次审核器，所以返回状态同样是<b>审核后的终态</b>。
     */
    @PutMapping("/{id}")
    public Result<ProductVO> update(@PathVariable Long id, @Valid @RequestBody ProductSaveRequest request) {
        ProductVO vo = productService.update(id, request);
        return Result.ok(auditOutcomeMessage(vo), vo);
    }

    /**
     * 变更商品状态。
     *
     * <p>P4 只开放两条卖家自主流转：
     * <ul>
     *   <li>{@code ON_SALE → OFF_SHELF}（下架）—— 不送审，返回状态恒为「已下架」；</li>
     *   <li>{@code OFF_SHELF → PENDING_REVIEW}（重新申请上架）—— <b>P7 起由审核链路接手</b>，
     *       返回状态是审核后的终态。</li>
     * </ul>
     */
    @PutMapping("/{id}/status")
    public Result<ProductVO> changeStatus(@PathVariable Long id,
                                          @Valid @RequestBody ProductStatusUpdateRequest request) {
        ProductVO vo = productService.changeStatus(id, request);
        return Result.ok(auditOutcomeMessage(vo), vo);
    }

    /**
     * 查询某商品的审核记录（{@code audit_time} 倒序）—— P7 新增（P7 开工指令 §五 参数 G）。
     *
     * <p><b>仅商品所有者可见</b>（游客 401、他人 403；管理员经 {@code requireOwner} 天然放行，
     * P9 会再放宽给管理员后台）。归属校验在服务层完成，Controller 只做转发。
     *
     * <p>本接口的存在意义：让"审核确实写进了 {@code product_audit}"这件事能在
     * <b>接口层与浏览器层</b>被验收，而不是只能查库；P9 后台可直接复用同一查询逻辑。
     */
    @GetMapping("/{id}/audits")
    public Result<List<AuditRecordVO>> audits(@PathVariable Long id) {
        return Result.ok(productAuditService.listByProduct(id));
    }

    /** 删除商品（逻辑删除；在售须先下架；交易中 / 已售出不可删除） */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        productService.delete(id);
        return Result.ok("商品已删除", null);
    }

    /**
     * 按<b>审核后的商品状态</b>生成面向用户的提示文案（P7）。
     *
     * <p>为什么文案放后端而不是前端拼（总指令第二十七条 + P7 执行纪律第 4 条）：
     * "什么状态对应什么说法"是业务语义，前端只能照搬展示；
     * 一旦前端自己 switch 状态拼文案，就会出现"后端加了新状态、前端提示词没跟上"的静默不一致。
     * 这里只做<b>展示层</b>的措辞映射，不涉及任何业务判断。
     *
     * <p>{@code REJECTED} 会把 {@code rejectReason}（后端已截断到 500 字）拼进文案，
     * 让用户一眼知道"为什么没通过"；该原因<b>只对本人生效</b>（公开市场接口不返回它）。
     */
    private String auditOutcomeMessage(ProductVO vo) {
        ProductStatus status = vo.getStatus();
        if (status == null) {
            return "操作成功";
        }
        // 2026-11-19 求购广场：求购帖与出售帖走同一条审核链路，但面向用户的话术不同
        // （"商品已上架"对一条求购需求是错的），这里按类型换措辞，判断逻辑完全共用。
        boolean want = vo.getProductType() == com.campus.market.enums.ProductType.WANT;
        String thing = want ? "需求" : "商品";
        return switch (status) {
            case ON_SALE -> want
                    ? "求购需求已通过审核，已进入求购广场"
                    : "商品已通过审核，已上架到公开市场";
            case REJECTED -> {
                String reason = vo.getRejectReason();
                yield (reason == null || reason.isBlank())
                        ? thing + "未通过审核，请修改后重新提交"
                        : thing + "未通过审核：" + reason;
            }
            case MANUAL_REVIEW -> thing + "已提交人工复核，请等待管理员处理";
            case OFF_SHELF -> thing + "已下架";
            case PENDING_REVIEW, AI_REVIEWING -> thing + "已提交，正在等待平台审核";
            default -> "操作成功";
        };
    }
}
