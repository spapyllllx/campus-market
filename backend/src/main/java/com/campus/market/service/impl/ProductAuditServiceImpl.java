package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.AdminReviewResultVO;
import com.campus.market.dto.AuditInput;
import com.campus.market.dto.AuditRecordVO;
import com.campus.market.dto.AuditResultVO;
import com.campus.market.entity.Category;
import com.campus.market.entity.Product;
import com.campus.market.entity.ProductAudit;
import com.campus.market.entity.ProductImage;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.AuditSource;
import com.campus.market.enums.ProductStatus;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.ProductAuditMapper;
import com.campus.market.mapper.ProductImageMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.AgentAuditLogService;
import com.campus.market.service.AgentAuditService;
import com.campus.market.service.ProductAuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 商品审核编排实现 —— P7。
 *
 * <p>本类是全系统<b>唯一能把商品自动置成 ON_SALE 的地方</b>，因此把三件事写得很明确：
 * <ol>
 *   <li><b>状态流转严格按状态机图走</b>：{@code PENDING_REVIEW → AI_REVIEWING → (APPROVED → ON_SALE | REJECTED | MANUAL_REVIEW)}。
 *       每一步写入前都用 {@link ProductStatus#isLegalTransition} 断言一次 ——
 *       这不是"仪式"，而是让"哪天有人加了一条越权的流转"当场炸在日志里，
 *       而不是等验收时才发现有商品没审核就上了架；</li>
 *   <li><b>异常绝不默认通过</b>（总指令第十三条 / 接口契约 §5.3）：审核器抛异常 → 转 {@code MANUAL_REVIEW} + 留痕。
 *       要注意 P7 的规则引擎是纯内存计算、不会失败，所以这条路径由测试用替身（mock）强制触发
 *       —— 它真正要保护的是 P8 接真 AI 之后（超时、限流、返回不可解析）；</li>
 *   <li><b>一次审核一行 {@code product_audit}</b>：反复编辑就反复留痕，不做限流（P7 参数 D 的安全默认）。</li>
 * </ol>
 *
 * <p><b>零 DDL</b>：{@code product_audit} 表 P1 就建齐了（含 {@code update_time}，
 * 所以 {@link ProductAudit} 继承 {@code BaseEntity} 是安全的 —— 与 {@code favorite} / {@code product_image}
 * 那种"没有 update_time 却继承 BaseEntity"的雷不同）。
 *
 * <p><b>为什么本类不调 {@code ProductService}</b>：会形成
 * {@code ProductService → ProductAuditService → ProductService} 的循环依赖。
 * 需要"回读详情"的场景一律由调用方（{@code ProductServiceImpl}）在审核返回后自己做，
 * 本类只返回结构化结果。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductAuditServiceImpl implements ProductAuditService {

    /** {@code product.reject_reason} 与 {@code product_audit.audit_comment} 都是 VARCHAR(500) */
    private static final int COMMENT_MAX = 500;

    private final ProductMapper productMapper;
    private final ProductAuditMapper productAuditMapper;
    private final ProductImageMapper productImageMapper;
    private final CategoryMapper categoryMapper;
    private final AgentAuditService agentAuditService;
    // P8 新增：agent_audit_log 落库委托（§8.7.10，经项目负责人确认的位置决策——
    // product_id/user_id NOT NULL 而 AuditInput 无 id，只能由持有商品上下文的编排层落库）。
    // 状态机 / 事务 / 降级 / product_audit 落库四个既有职责零改动。
    private final AgentAuditLogService agentAuditLogService;

    // ------------------------------------------------------------------ 审核

    @Override
    @Transactional
    public AuditResultVO audit(Long productId) {
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }
        if (product.getStatus() != ProductStatus.PENDING_REVIEW) {
            // 防御性守卫：只有"刚提交/刚重新提交"的商品才该被自动审核。
            // 宁可这次审核不跑（返回 null，调用方按原状态回读），也不允许一条意外的调用
            // 把在售商品的状态改写掉 —— 那等于"第二个能把商品置成 ON_SALE 的入口"。
            log.warn("[audit] 商品 id={} 当前状态为 {}，不是待审核，跳过自动审核",
                    productId, product.getStatus());
            return null;
        }

        LocalDateTime now = LocalDateTime.now();

        // ① 审核链路启动：待审核 → AI审核中（同事务内的瞬时态，见接口契约 §4.1 P7 说明）
        transition(product, ProductStatus.AI_REVIEWING, now);

        // ② 调审核器。异常在这里被吃掉并降级 —— 不能让"审核器坏了"把"商品已发布"一起回滚掉
        AuditResultVO outcome = runAuditor(product);

        // ③ 结论 → 商品状态（严格按接口契约 §8.7.5）
        ProductStatus finalStatus = applyOutcome(product, outcome, now);

        // ④ 留痕：一次审核一行
        saveAuditRecord(product, outcome);

        log.info("[audit] 商品 id={} title={} → {}（result={} riskScore={} riskLevel={} types={}）",
                productId, product.getTitle(), finalStatus, outcome.getResult(),
                outcome.getRiskScore(), outcome.getRiskLevel(), outcome.riskTypesAsText());
        return outcome;
    }

    /**
     * 调审核器；任何异常都降级为"转人工复核"并写进 {@code audit_comment}（§5.3）。
     *
     * <p>P8 新增：无论成功 / 失败，都在这里计得耗时并落一行 {@code agent_audit_log}
     * （成功 = 结构化结果 + raw_output；失败 = ERROR 行，§5.3 / §8.7.10）。
     * 日志落库失败不会打断审核链路（见 {@code AgentAuditLogService}）。
     */
    private AuditResultVO runAuditor(Product product) {
        AuditInput input = AuditInput.of(product, loadCategoryName(product.getCategoryId()), hasImage(product));
        long start = System.currentTimeMillis();
        AuditResultVO outcome = null;
        Exception error = null;
        try {
            outcome = agentAuditService.audit(input);
            return outcome;
        } catch (Exception e) {
            error = e;
            // 禁止默认通过（总指令第十三条）。这里刻意不判断异常类型：
            // 超时、限流、鉴权失败、返回不可解析……对"能不能自动放行"这件事来说是同一件事，
            // 都只能得出"不敢放行"。
            log.error("[audit] 商品 id={} 审核器调用失败，转入人工复核（不默认通过）",
                    product.getId(), e);
            AuditResultVO degraded = new AuditResultVO();
            degraded.setAgentVersion(agentAuditService.agentVersion());
            degraded.setResult(AuditResult.MANUAL_REVIEW);
            degraded.setSuggestion("审核器异常，已转入人工复核，请等待管理员处理。");
            degraded.getRiskTypes().add("AUDITOR_ERROR");
            degraded.getReasons().add("审核器异常，已转入人工复核：" + rootMessage(e));
            return degraded;
        } finally {
            // 成功时 outcome 为审核器结构化结果；失败时 outcome 为 null → 落 ERROR 行（§5.3）
            agentAuditLogService.record(product, outcome, error, System.currentTimeMillis() - start);
        }
    }

    /**
     * 把审核结论落到商品状态。返回最终状态。
     *
     * <p>三分支（接口契约 §8.7.5）：
     * <ul>
     *   <li>{@code PASS} → {@code APPROVED} →（同事务）{@code ON_SALE}，写 {@code publish_time}，清空 {@code reject_reason}；</li>
     *   <li>{@code REJECT} → {@code REJECTED}，写 {@code reject_reason}；</li>
     *   <li>{@code MANUAL_REVIEW} → {@code MANUAL_REVIEW}，<b>不动 {@code reject_reason}</b>
     *       （它只表达"被拒原因"，转人工不是拒绝）。</li>
     * </ul>
     */
    private ProductStatus applyOutcome(Product product, AuditResultVO outcome, LocalDateTime now) {
        AuditResult result = outcome.getResult();
        String summary = outcomeSummary(outcome);

        if (result == AuditResult.PASS) {
            // 「审核通过 → 上架」的落终态写法提取为 applyApprovedOnSale，
            // P9 的人工复核通过分支复用同一段（不让两条路径各写一份）
            return applyApprovedOnSale(product, now);
        }

        if (result == AuditResult.REJECT) {
            productMapper.update(null, new LambdaUpdateWrapper<Product>()
                    .eq(Product::getId, product.getId())
                    .set(Product::getStatus, ProductStatus.REJECTED)
                    .set(Product::getAuditTime, now)
                    .set(Product::getRejectReason, truncate(summary, COMMENT_MAX)));
            return ProductStatus.REJECTED;
        }

        // 转人工复核：不写 reject_reason（它只表达"被拒原因"，转人工不是拒绝）
        productMapper.update(null, new LambdaUpdateWrapper<Product>()
                .eq(Product::getId, product.getId())
                .set(Product::getStatus, ProductStatus.MANUAL_REVIEW)
                .set(Product::getAuditTime, now));
        return ProductStatus.MANUAL_REVIEW;
    }

    /** 写一步状态流转，并断言这条边在状态机真值表里合法 */
    private void transition(Product product, ProductStatus target, LocalDateTime now) {
        ProductStatus from = product.getStatus();
        if (!ProductStatus.isLegalTransition(from, target)) {
            // 走到这里说明代码里出现了状态机图之外的流转 —— 直接抛，别让它悄悄落库
            throw new BusinessException(ResultCode.ERROR,
                    "非法状态流转：「" + from + "」→「" + target + "」，审核链路已中止");
        }
        productMapper.update(null, new LambdaUpdateWrapper<Product>()
                .eq(Product::getId, product.getId())
                .set(Product::getStatus, target)
                .set(Product::getAuditTime, now));
        product.setStatus(target);
    }

    /** 落一行 {@code product_audit}（一次审核一行） */
    private void saveAuditRecord(Product product, AuditResultVO outcome) {
        ProductAudit record = new ProductAudit();
        record.setProductId(product.getId());
        record.setUserId(product.getUserId());
        // 名称快照：商品改名 / 被删除后，历史审核记录仍然读得懂
        record.setProductTitle(truncate(product.getTitle(), 100));
        record.setAuditResult(outcome.getResult());
        // 规则引擎属 AI 侧（P9 的人工复核才是 MANUAL）
        record.setAuditSource(AuditSource.AI);
        record.setAuditComment(truncate(outcomeSummary(outcome), COMMENT_MAX));
        record.setAuditTime(LocalDateTime.now());
        // final_result / manual_reviewed / reviewer_id 留给 P9 人工复核回填，此处不写
        productAuditMapper.insert(record);
    }

    // ------------------------------------------------------------------ 审核记录查询

    @Override
    public List<AuditRecordVO> listByProduct(Long productId) {
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }
        // 仅所有者可见（管理员天然放行，P9 会再放宽给管理员后台）
        SecurityUtils.requireOwner(product.getUserId());

        String version = agentAuditService.agentVersion();
        return productAuditMapper.selectList(new LambdaQueryWrapper<ProductAudit>()
                        .eq(ProductAudit::getProductId, productId)
                        .orderByDesc(ProductAudit::getAuditTime)
                        .orderByDesc(ProductAudit::getId))
                .stream()
                .map(entity -> AuditRecordVO.from(entity, version))
                .toList();
    }

    // ------------------------------------------------------------------ 人工复核（P9）

    @Override
    @Transactional
    public AdminReviewResultVO manualReview(Long productId, boolean approve, String comment) {
        // 第二层权限校验：路由侧 /admin/** 已有 hasRole(ADMIN)，这里再拦一次
        // （与 AdminUserController 的既有口径一致 —— 一旦有人误改 SecurityConfig，这行是最后一道保险）
        SecurityUtils.requireAdmin();
        Long reviewerId = SecurityUtils.getCurrentUserId();

        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }

        String text = normalizeText(comment);
        if (!approve && text == null) {
            // reject_reason 会原样出现在卖家的「我的商品」里，空拒绝理由等于把卖家晾在那里
            throw new BusinessException(ResultCode.PARAM_ERROR, "人工复核拒绝必须填写拒绝原因");
        }

        if (product.getStatus() != ProductStatus.MANUAL_REVIEW) {
            // 刻意不用状态机兜底一句"非法流转"就打发：管理员需要知道商品现在到底是什么状态
            throw new BusinessException(ResultCode.CONFLICT,
                    "商品当前状态为「" + product.getStatus().getLabel() + "」，不在人工复核队列中");
        }

        LocalDateTime now = LocalDateTime.now();
        ProductStatus finalStatus;
        if (approve) {
            // 与自动审核 PASS 分支共用的落终态写法（APPROVED 瞬时态 → 同事务上架）
            finalStatus = applyApprovedOnSale(product, now);
        } else {
            // 先过状态机真值表（MANUAL_REVIEW → REJECTED），再补 reject_reason
            transition(product, ProductStatus.REJECTED, now);
            productMapper.update(null, new LambdaUpdateWrapper<Product>()
                    .eq(Product::getId, product.getId())
                    .set(Product::getStatus, ProductStatus.REJECTED)
                    .set(Product::getAuditTime, now)
                    .set(Product::getRejectReason, truncate(text, COMMENT_MAX)));
            finalStatus = ProductStatus.REJECTED;
        }

        AuditResult finalResult = approve ? AuditResult.PASS : AuditResult.REJECT;
        Long recordId = saveManualAuditRecord(product, finalResult, text, reviewerId, now);
        // 原 AI 行只把 manual_reviewed 置 1（不改结论）——「AI 说了什么」与「人判了什么」要分得开
        markPreviousAiRowReviewed(product.getId());

        log.info("[manual-review] 商品 id={} title={} 人工复核{} → {}（reviewer={} product_audit.id={}）",
                productId, product.getTitle(), approve ? "通过" : "拒绝", finalStatus, reviewerId, recordId);

        AdminReviewResultVO vo = new AdminReviewResultVO();
        vo.setProductId(product.getId());
        vo.setProductStatus(finalStatus);
        vo.setProductStatusLabel(finalStatus.getLabel());
        vo.setFinalResult(finalResult);
        vo.setFinalResultLabel(finalResult.getLabel());
        vo.setAuditRecordId(recordId);
        vo.setReviewerId(reviewerId);
        vo.setManualReviewed(1);
        vo.setAuditTime(now);
        return vo;
    }

    /**
     * 「审核通过 → 上架」的落终态写法 —— 自动审核的 PASS 分支与人工复核通过分支<b>共用</b>。
     *
     * <p>抽出来的理由不是为了少写两行，而是为了让"人工通过"与"自动通过"在状态机上
     * <b>可证明是同一件事</b>：都经过 {@code APPROVED} 瞬时态、都在同一事务内写
     * {@code publish_time} 并清空 {@code reject_reason}。两份拷贝迟早会漂移。
     */
    private ProductStatus applyApprovedOnSale(Product product, LocalDateTime now) {
        // APPROVED 是"审核通过、等待上架"的瞬时态：按状态机图，先 APPROVED 再 ON_SALE，同一事务
        transition(product, ProductStatus.APPROVED, now);
        productMapper.update(null, new LambdaUpdateWrapper<Product>()
                .eq(Product::getId, product.getId())
                .set(Product::getStatus, ProductStatus.ON_SALE)
                .set(Product::getAuditTime, now)
                .set(Product::getPublishTime, now)
                .set(Product::getRejectReason, null));
        return ProductStatus.ON_SALE;
    }

    /**
     * 人工复核留痕：新增一行 {@code audit_source = MANUAL}（接口契约 §6.11 P9 落地说明）。
     *
     * <p>{@code final_result} 落在这一行 —— 人工行本身就是终裁结论；AI 行的结论保持原样。
     */
    private Long saveManualAuditRecord(Product product, AuditResult result, String comment,
                                       Long reviewerId, LocalDateTime now) {
        ProductAudit record = new ProductAudit();
        record.setProductId(product.getId());
        record.setUserId(product.getUserId());
        record.setProductTitle(truncate(product.getTitle(), 100));
        record.setAuditResult(result);
        record.setAuditSource(AuditSource.MANUAL);
        record.setFinalResult(result);
        record.setManualReviewed(1);
        record.setReviewerId(reviewerId);
        record.setAuditComment(truncate(manualComment(result, comment), COMMENT_MAX));
        record.setAuditTime(now);
        productAuditMapper.insert(record);
        return record.getId();
    }

    /** 人工复核意见文案（P9 参数 D 的安全默认）：两条链路都能看懂"谁改判了什么" */
    private String manualComment(AuditResult result, String comment) {
        if (result == AuditResult.REJECT) {
            return "人工复核拒绝：" + comment;
        }
        return comment == null
                ? "人工复核通过：管理员确认商品合规，予以放行"
                : "人工复核通过：" + comment;
    }

    /**
     * 把"被复核的那条 AI 行"标记为已经过人工复核（{@code manual_reviewed}: 0 → 1）。
     *
     * <p><b>只置这一个字段</b>：{@code final_result} 属于人工行，
     * 改写 AI 行会让"AI 原本判了什么"永久丢失（复核的价值就在于能对照）。
     */
    private void markPreviousAiRowReviewed(Long productId) {
        List<ProductAudit> rows = productAuditMapper.selectList(new LambdaQueryWrapper<ProductAudit>()
                .eq(ProductAudit::getProductId, productId)
                .eq(ProductAudit::getAuditSource, AuditSource.AI)
                .eq(ProductAudit::getManualReviewed, 0)
                .orderByDesc(ProductAudit::getAuditTime)
                .orderByDesc(ProductAudit::getId));
        if (rows.isEmpty()) {
            // MANUAL_REVIEW 的商品理论上必有一条 AI 行；真没有也不阻断人工结论（只记日志）
            log.warn("[manual-review] 商品 id={} 未找到待复核的 AI 审核行，跳过 manual_reviewed 回填", productId);
            return;
        }
        productAuditMapper.update(null, new LambdaUpdateWrapper<ProductAudit>()
                .eq(ProductAudit::getId, rows.get(0).getId())
                .set(ProductAudit::getManualReviewed, 1));
    }

    /** 去空白；空串与 null 统一成 null（"没填"只有一种表达） */
    private String normalizeText(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    // ------------------------------------------------------------------ 工具

    /**
     * 审核意见摘要：{@code riskTypes} 用 {@code 、} 连接 + 首条 {@code reason}。
     *
     * <p>为什么不直接把 {@code reasons} 全量拼接：{@code audit_comment} 只有 500 字符，
     * 而原因可能有多条；摘要保留"标签 + 最关键的一条"，完整细节在响应与日志里。
     */
    private String outcomeSummary(AuditResultVO outcome) {
        StringBuilder sb = new StringBuilder();
        if (!outcome.getRiskTypes().isEmpty()) {
            sb.append("风险类型：").append(String.join("、", outcome.getRiskTypes()));
        }
        String first = outcome.firstReason();
        if (first != null) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(first);
        }
        if (result0(outcome) == AuditResult.PASS) {
            String version = outcome.getAgentVersion() == null ? agentAuditService.agentVersion() : outcome.getAgentVersion();
            return "审核通过，未命中风险规则（审核器 " + version + "）" + (sb.length() == 0 ? "" : "：" + sb);
        }
        return sb.length() == 0 ? "无审核意见" : sb.toString();
    }

    private AuditResult result0(AuditResultVO outcome) {
        return outcome.getResult();
    }

    /** 商品是否有图（主图或相册任一） */
    private boolean hasImage(Product product) {
        if (product.getCoverImage() != null && !product.getCoverImage().isBlank()) {
            return true;
        }
        return productImageMapper.selectCount(new LambdaQueryWrapper<ProductImage>()
                .eq(ProductImage::getProductId, product.getId())) > 0;
    }

    private String loadCategoryName(Long categoryId) {
        Category category = categoryId == null ? null : categoryMapper.selectById(categoryId);
        return category == null ? null : category.getName();
    }

    private String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
