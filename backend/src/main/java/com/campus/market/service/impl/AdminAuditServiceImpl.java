package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.AdminAuditHistoryVO;
import com.campus.market.dto.AdminAuditItemVO;
import com.campus.market.dto.AdminAuditQuery;
import com.campus.market.dto.AdminReviewResultVO;
import com.campus.market.dto.AgentAuditLogVO;
import com.campus.market.entity.AgentAuditLog;
import com.campus.market.entity.Category;
import com.campus.market.entity.Product;
import com.campus.market.entity.ProductAudit;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.ProductStatus;
import com.campus.market.mapper.AgentAuditLogMapper;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.ProductAuditMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.AdminAuditService;
import com.campus.market.service.ProductAuditService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 管理员审核工作台实现 —— P9（接口契约 §8.8）。
 *
 * <p>三个只读查询 + 两个转发动作。写法上刻意保持三件事：
 * <ol>
 *   <li><b>批量取数，不做 N+1</b>：一页最多 100 件商品，分类名 / 卖家 / 信誉分 / 最近一次审核，
 *       都用 {@code in(...)} 一次查回内存再分组，而不是逐件商品查四次；</li>
 *   <li><b>"最近一次"的判定与 P7 的排序口径一致</b>：{@code audit_time} 倒序、{@code id} 倒序兜底。
 *       放在内存里做是等价的（同一 product_id 的行数是个位数），但必须与 §8.7.7 同口径；</li>
 *   <li><b>容错历史数据</b>：{@code reasons} 不是合法 JSON 数组、某件商品没有 AI 日志、
 *       卖家已被删除……这些都不该让整个复核工作台打不开（记 WARN 并按可读降级）。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAuditServiceImpl implements AdminAuditService {

    /** MySQL 的 LIKE 默认转义字符就是反斜杠，只需把用户输入里的通配符转义掉（与 ProductServiceImpl 同口径） */
    private static final String LIKE_ESCAPE_CHARS = "\\%_";

    private final ProductMapper productMapper;
    private final ProductAuditMapper productAuditMapper;
    private final AgentAuditLogMapper agentAuditLogMapper;
    private final CategoryMapper categoryMapper;
    private final UserMapper userMapper;
    private final UserCreditMapper userCreditMapper;

    /**
     * 人工复核的状态流转<b>转发</b>给编排层（唯一出口），本类不自己写状态逻辑。
     * 依赖方向：{@code AdminAuditService → ProductAuditService}，不反向依赖。
     */
    private final ProductAuditService productAuditService;

    /** {@code agent_audit_log.reasons} 是 JSON 数组字符串，展示前要还原成数组 */
    private final ObjectMapper objectMapper;

    // ------------------------------------------------------------------ 待复核列表

    @Override
    public PageResult<AdminAuditItemVO> listPending(AdminAuditQuery query) {
        SecurityUtils.requireAdmin();
        String keyword = normalizeText(query.getKeyword());

        Page<Product> page = productMapper.selectPage(
                new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<Product>()
                        .eq(Product::getStatus, ProductStatus.MANUAL_REVIEW)
                        .like(keyword != null, Product::getTitle, keyword == null ? "" : escapeLike(keyword))
                        // 「进入复核的时间」= product.audit_time（转人工时写入，见 §8.7.5）
                        .orderByDesc(Product::getAuditTime)
                        .orderByDesc(Product::getId));

        List<AdminAuditItemVO> items = assembleItems(page.getRecords());
        return new PageResult<>(items, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /** 批量组装待复核条目（5 次查询封顶，与页大小无关） */
    private List<AdminAuditItemVO> assembleItems(List<Product> products) {
        if (products.isEmpty()) {
            return List.of();
        }
        List<Long> productIds = products.stream().map(Product::getId).toList();
        List<Long> sellerIds = products.stream().map(Product::getUserId).filter(Objects::nonNull).distinct().toList();

        Map<Long, String> categoryNames = loadCategoryNames(
                products.stream().map(Product::getCategoryId).filter(Objects::nonNull).distinct().toList());
        Map<Long, User> sellers = loadUsers(sellerIds);
        Map<Long, Integer> credits = loadCreditScores(sellerIds);

        // 最近一次 product_audit（结论 / 来源 / 中文摘要）
        Map<Long, ProductAudit> latestAudits = latestByProduct(
                productAuditMapper.selectList(new LambdaQueryWrapper<ProductAudit>()
                        .in(ProductAudit::getProductId, productIds)),
                ProductAudit::getProductId, ProductAudit::getAuditTime, ProductAudit::getId);

        // 最近一次 agent_audit_log（风险分 / 等级 / 类型 / 原因 / 调用元信息）
        Map<Long, AgentAuditLog> latestLogs = latestByProduct(
                agentAuditLogMapper.selectList(new LambdaQueryWrapper<AgentAuditLog>()
                        .in(AgentAuditLog::getProductId, productIds)),
                AgentAuditLog::getProductId, AgentAuditLog::getAuditTime, AgentAuditLog::getId);

        List<AdminAuditItemVO> items = new ArrayList<>(products.size());
        for (Product product : products) {
            AdminAuditItemVO vo = new AdminAuditItemVO();
            vo.setProductId(product.getId());
            vo.setTitle(product.getTitle());
            vo.setCoverImage(product.getCoverImage());
            vo.setPrice(product.getPrice());
            vo.setCategoryName(categoryNames.get(product.getCategoryId()));
            vo.setStatus(product.getStatus());
            vo.setStatusLabel(product.getStatus() == null ? null : product.getStatus().getLabel());
            vo.setRejectReason(product.getRejectReason());
            vo.setAuditTime(product.getAuditTime());
            vo.setCreateTime(product.getCreateTime());

            vo.setSellerId(product.getUserId());
            User seller = sellers.get(product.getUserId());
            if (seller != null) {
                // 只给昵称：手机号 / 学号等隐私字段不进后台列表（总指令第二十六条）
                vo.setSellerNickname(seller.getNickname());
            }
            vo.setSellerCreditScore(credits.get(product.getUserId()));

            ProductAudit audit = latestAudits.get(product.getId());
            if (audit != null) {
                vo.setAuditResult(audit.getAuditResult());
                vo.setAuditResultLabel(audit.getAuditResult() == null ? null : audit.getAuditResult().getLabel());
                vo.setAuditSource(audit.getAuditSource());
                vo.setAuditSourceLabel(audit.getAuditSource() == null ? null : audit.getAuditSource().getLabel());
                vo.setAuditComment(audit.getAuditComment());
            }

            AgentAuditLog auditLog = latestLogs.get(product.getId());
            if (auditLog != null) {
                vo.setAgentVersion(auditLog.getAgentVersion());
                vo.setRiskScore(auditLog.getRiskScore());
                vo.setRiskLevel(auditLog.getRiskLevel());
                vo.setRiskLevelLabel(auditLog.getRiskLevel() == null ? null : auditLog.getRiskLevel().getLabel());
                vo.setRiskTypes(splitCsv(auditLog.getRiskTypes()));
                vo.setReasons(parseReasons(auditLog.getReasons()));
                vo.setSuggestion(auditLog.getSuggestion());
                vo.setSuccess(auditLog.getSuccess());
                vo.setErrorMessage(auditLog.getErrorMessage());
                vo.setDurationMs(auditLog.getDurationMs());
            }
            items.add(vo);
        }
        return items;
    }

    // ------------------------------------------------------------------ 审核历史

    @Override
    public PageResult<AdminAuditHistoryVO> listHistory(AdminAuditQuery query) {
        SecurityUtils.requireAdmin();
        String keyword = normalizeText(query.getKeyword());

        Page<ProductAudit> page = productAuditMapper.selectPage(
                new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<ProductAudit>()
                        .eq(query.getAuditResult() != null, ProductAudit::getAuditResult, query.getAuditResult())
                        .eq(query.getAuditSource() != null, ProductAudit::getAuditSource, query.getAuditSource())
                        .eq(query.getManualReviewed() != null, ProductAudit::getManualReviewed,
                                query.getManualReviewed())
                        // 按"审核当时的名称快照"搜，商品改名后老记录照样搜得到
                        .like(keyword != null, ProductAudit::getProductTitle,
                                keyword == null ? "" : escapeLike(keyword))
                        .orderByDesc(ProductAudit::getAuditTime)
                        .orderByDesc(ProductAudit::getId));

        List<AdminAuditHistoryVO> list = page.getRecords().stream()
                .map(AdminAuditHistoryVO::from)
                .collect(Collectors.toCollection(ArrayList::new));

        // 复核人昵称：只对"确实有复核人的行"批量查一次
        Set<Long> reviewerIds = page.getRecords().stream()
                .map(ProductAudit::getReviewerId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (!reviewerIds.isEmpty()) {
            Map<Long, String> names = loadUsers(new ArrayList<>(reviewerIds)).values().stream()
                    .filter(u -> u.getId() != null)
                    .collect(Collectors.toMap(User::getId, u -> u.getNickname() == null ? "" : u.getNickname(),
                            (a, b) -> a));
            for (AdminAuditHistoryVO vo : list) {
                vo.setReviewerNickname(names.get(vo.getReviewerId()));
            }
        }
        return new PageResult<>(list, page.getTotal(), page.getCurrent(), page.getSize());
    }

    // ------------------------------------------------------------------ Agent 日志（只读）

    @Override
    public List<AgentAuditLogVO> listAgentLogs(Long productId) {
        SecurityUtils.requireAdmin();
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }
        return agentAuditLogMapper.selectList(new LambdaQueryWrapper<AgentAuditLog>()
                        .eq(AgentAuditLog::getProductId, productId)
                        .orderByDesc(AgentAuditLog::getAuditTime)
                        .orderByDesc(AgentAuditLog::getId))
                .stream()
                .map(row -> {
                    AgentAuditLogVO vo = AgentAuditLogVO.from(row);
                    vo.setRiskTypes(splitCsv(row.getRiskTypes()));
                    vo.setReasons(parseReasons(row.getReasons()));
                    return vo;
                })
                .toList();
    }

    // ------------------------------------------------------------------ 人工复核动作（转发编排层）

    @Override
    public AdminReviewResultVO approve(Long productId, String comment) {
        SecurityUtils.requireAdmin();
        return productAuditService.manualReview(productId, true, comment);
    }

    @Override
    public AdminReviewResultVO reject(Long productId, String comment) {
        SecurityUtils.requireAdmin();
        return productAuditService.manualReview(productId, false, comment);
    }

    // ------------------------------------------------------------------ 工具

    private Map<Long, String> loadCategoryNames(List<Long> categoryIds) {
        if (categoryIds.isEmpty()) {
            return Map.of();
        }
        return categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                        .in(Category::getId, categoryIds))
                .stream()
                .collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));
    }

    private Map<Long, User> loadUsers(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectList(new LambdaQueryWrapper<User>()
                        .in(User::getId, userIds))
                .stream()
                .collect(Collectors.toMap(User::getId, u -> u, (a, b) -> a));
    }

    /** 卖家信誉分；无 {@code user_credit} 记录时不出现在 map 里（前端显示 "-"，不显示 0） */
    private Map<Long, Integer> loadCreditScores(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> result = new HashMap<>();
        for (UserCredit credit : userCreditMapper.selectList(new LambdaQueryWrapper<UserCredit>()
                .in(UserCredit::getUserId, userIds))) {
            result.put(credit.getUserId(), credit.getCreditScore());
        }
        return result;
    }

    /**
     * 每个商品取"最近一次"记录 —— 排序口径严格对齐 §8.7.7 / §8.8.4：
     * {@code audit_time} 倒序，{@code audit_time} 相同或为空时用 {@code id} 倒序兜底。
     */
    private static <T> Map<Long, T> latestByProduct(List<T> rows, Function<T, Long> productIdGetter,
                                                    Function<T, LocalDateTime> timeGetter,
                                                    Function<T, Long> idGetter) {
        Map<Long, T> latest = new HashMap<>();
        for (T row : rows) {
            Long productId = productIdGetter.apply(row);
            if (productId == null) {
                continue;
            }
            T current = latest.get(productId);
            if (current == null || isNewer(row, current, timeGetter, idGetter)) {
                latest.put(productId, row);
            }
        }
        return latest;
    }

    private static <T> boolean isNewer(T candidate, T current,
                                       Function<T, LocalDateTime> timeGetter, Function<T, Long> idGetter) {
        LocalDateTime candidateTime = timeGetter.apply(candidate);
        LocalDateTime currentTime = timeGetter.apply(current);
        if (candidateTime != null && currentTime != null) {
            if (!candidateTime.isEqual(currentTime)) {
                return candidateTime.isAfter(currentTime);
            }
        } else if (candidateTime != null) {
            return true;
        } else if (currentTime != null) {
            return false;
        }
        Long candidateId = idGetter.apply(candidate);
        Long currentId = idGetter.apply(current);
        return (candidateId == null ? 0L : candidateId) > (currentId == null ? 0L : currentId);
    }

    /** 逗号分隔串 → 数组（{@code risk_types}；空值给空数组，前端不必判 null） */
    private List<String> splitCsv(String value) {
        if (value == null || value.isBlank()) {
            return new ArrayList<>();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * {@code reasons} 是 JSON 数组字符串 → 还原成数组。
     *
     * <p>解析失败时**不抛异常**：把原文当成一条原因返回（记 WARN）。
     * 理由是复核页的职责是"让人看懂 AI 说了什么"，因为一条历史脏数据就让整个页面打不开，
     * 比显示一句原始文本糟糕得多。
     */
    private List<String> parseReasons(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
            return parsed == null ? new ArrayList<>() : new ArrayList<>(parsed);
        } catch (Exception e) {
            log.warn("[admin-audit] reasons 不是合法 JSON 数组，按原文返回：{}", json);
            List<String> fallback = new ArrayList<>();
            fallback.add(json);
            return fallback;
        }
    }

    /** 去空白；空串与 null 统一成 null，避免"传了空关键词"变成 {@code LIKE '%%'} 之外的多余条件 */
    private String normalizeText(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String escapeLike(String raw) {
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (LIKE_ESCAPE_CHARS.indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
