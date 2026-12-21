package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.AdminReportQuery;
import com.campus.market.dto.ReportCreateRequest;
import com.campus.market.dto.ReportHandleRequest;
import com.campus.market.dto.ReportVO;
import com.campus.market.entity.Product;
import com.campus.market.entity.Report;
import com.campus.market.entity.User;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ReportReasonType;
import com.campus.market.enums.ReportStatus;
import com.campus.market.enums.ReportTargetType;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.ReportMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.ReportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 举报服务实现 —— 举报功能（2026-11-18）。
 *
 * <p>设计口径（与违约模块保持一致的思路）：
 * <ul>
 *   <li><b>用户只能申报、不能自裁</b>：提交举报只落 PENDING，商品照旧在售；</li>
 *   <li><b>管理员是唯一处置点</b>：通过 → 下架商品，驳回 → 不动商品，处理结果不可翻转；</li>
 *   <li><b>防刷靠 DB</b>：唯一键 {@code uk_report_reporter_target} 兜住并发窗口，
 *       服务层预查只是为了给友好文案（否则用户看到的是 500）。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportServiceImpl implements ReportService {

    private static final int MAX_DESCRIPTION = 500;
    private static final int MAX_NOTE = 255;

    private final ReportMapper reportMapper;
    private final ProductMapper productMapper;
    private final UserMapper userMapper;

    // ------------------------------------------------------------------ 用户提交

    @Override
    @Transactional
    public ReportVO create(ReportCreateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (request == null || request.getProductId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "被举报的商品ID不能为空");
        }
        ReportReasonType reasonType = parseReasonType(request.getReasonType());
        String description = normalizeText(request.getDescription(), MAX_DESCRIPTION, "补充说明");

        Product product = productMapper.selectById(request.getProductId());
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");           // 410
        }
        if (Objects.equals(product.getUserId(), userId)) {
            // 自己举报自己没有意义，且会给管理员制造噪音；真要下架自己的商品走"下架"功能
            throw new BusinessException(ResultCode.FORBIDDEN, "不能举报自己发布的商品");              // 403
        }

        // 预查只为给友好文案；真正的并发兜底是下面的 DuplicateKeyException + 唯一键
        Long exists = reportMapper.selectCount(new LambdaQueryWrapper<Report>()
                .eq(Report::getReporterId, userId)
                .eq(Report::getTargetType, ReportTargetType.PRODUCT)
                .eq(Report::getTargetId, product.getId()));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "你已经举报过这件商品，请等待管理员处理"); // 409
        }

        Report report = new Report();
        report.setReporterId(userId);
        report.setTargetType(ReportTargetType.PRODUCT);
        report.setTargetId(product.getId());
        report.setReasonType(reasonType);
        report.setDescription(description);
        report.setStatus(ReportStatus.PENDING);
        try {
            reportMapper.insert(report);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.CONFLICT, "你已经举报过这件商品，请等待管理员处理");
        }
        log.info("[report-create] 用户 {} 举报商品 {}（{}），reasonType={}, descriptionLength={}",
                userId, product.getId(), product.getTitle(), reasonType,
                description == null ? 0 : description.length());
        return toVO(report, product, userMapper.selectById(userId));
    }

    // ------------------------------------------------------------------ 管理员列表

    @Override
    public PageResult<ReportVO> adminList(AdminReportQuery query) {
        AdminReportQuery q = query == null ? new AdminReportQuery() : query;

        LambdaQueryWrapper<Report> wrapper = new LambdaQueryWrapper<>();
        String statusText = trimToNull(q.getStatus());
        if (statusText != null) {
            wrapper.eq(Report::getStatus, parseStatus(statusText));
        }
        String reasonText = trimToNull(q.getReasonType());
        if (reasonText != null) {
            wrapper.eq(Report::getReasonType, parseReasonType(reasonText));
        }

        long total = reportMapper.selectCount(wrapper);
        if (total == 0) {
            return PageResult.empty(q.getPageNum(), q.getPageSize());
        }
        long offset = (q.getPageNum() - 1) * q.getPageSize();
        List<Report> list = reportMapper.selectList(wrapper
                .orderByDesc(Report::getCreateTime)
                .orderByDesc(Report::getId)
                .last("LIMIT " + offset + ", " + q.getPageSize()));

        // 批量联查商品 / 用户，避免 N+1
        Set<Long> productIds = list.stream().map(Report::getTargetId).collect(Collectors.toSet());
        Set<Long> userIds = list.stream().map(Report::getReporterId).collect(Collectors.toSet());
        Map<Long, Product> productMap = productIds.isEmpty() ? Map.of()
                : productMapper.selectList(new LambdaQueryWrapper<Product>().in(Product::getId, productIds))
                .stream().collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));
        Map<Long, User> userMap = userIds.isEmpty() ? Map.of()
                : userMapper.selectList(new LambdaQueryWrapper<User>().in(User::getId, userIds))
                .stream().collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a));

        List<ReportVO> vos = list.stream()
                .map(r -> toVO(r, productMap.get(r.getTargetId()), userMap.get(r.getReporterId())))
                .collect(Collectors.toList());
        return new PageResult<>(vos, total, q.getPageNum(), q.getPageSize());
    }

    // ------------------------------------------------------------------ 管理员处理

    @Override
    @Transactional
    public ReportVO handle(Long reportId, ReportHandleRequest request) {
        Long adminId = SecurityUtils.getCurrentUserId();
        if (reportId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "举报ID不能为空");
        }
        Report report = reportMapper.selectById(reportId);
        if (report == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "举报记录不存在或已被删除");        // 410
        }
        if (report.getStatus() != ReportStatus.PENDING) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "该举报已处理过（" + report.getStatus().getLabel() + "），不能重复处理");           // 409
        }
        String action = trimToNull(request == null ? null : request.getAction());
        if (action == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "action 不能为空（ACCEPT / REJECT）");
        }
        boolean accept;
        if ("ACCEPT".equalsIgnoreCase(action)) {
            accept = true;
        } else if ("REJECT".equalsIgnoreCase(action)) {
            accept = false;
        } else {
            throw new BusinessException(ResultCode.PARAM_ERROR, "action 只能是 ACCEPT 或 REJECT");
        }
        String note = normalizeText(request.getNote(), MAX_NOTE, "处理备注");

        Product product = productMapper.selectById(report.getTargetId());
        if (accept) {
            report.setStatus(ReportStatus.ACCEPTED);
            // 只有"当前状态允许下架"才动商品（ON_SALE / TRADING → OFF_SHELF）；
            // 已被卖家下架或已售出的，不动它，也不因此让举报失败 —— 记录照样成立。
            if (product != null
                    && ProductStatus.isLegalTransition(product.getStatus(), ProductStatus.OFF_SHELF)) {
                ProductStatus from = product.getStatus();
                product.setStatus(ProductStatus.OFF_SHELF);
                productMapper.updateById(product);
                log.info("[report-handle] 举报 {} 成立：商品 {} 已下架（{} → OFF_SHELF）",
                        reportId, product.getId(), from);
            }
        } else {
            report.setStatus(ReportStatus.REJECTED);
        }
        report.setHandleBy(adminId);
        report.setHandleTime(LocalDateTime.now());
        report.setHandleNote(note);
        reportMapper.updateById(report);

        log.info("[report-handle] 举报 {} 由管理员 {} 处理为 {}，note={}",
                reportId, adminId, report.getStatus(), note);
        return toVO(report, product, userMapper.selectById(report.getReporterId()));
    }

    // ------------------------------------------------------------------ 私有

    private ReportVO toVO(Report report, Product product, User reporter) {
        ReportVO vo = new ReportVO();
        vo.setId(report.getId());

        ReportTargetType targetType = report.getTargetType() == null
                ? ReportTargetType.PRODUCT : report.getTargetType();
        vo.setTargetType(targetType.name());
        vo.setTargetTypeLabel(targetType.getLabel());
        vo.setTargetId(report.getTargetId());
        vo.setProductTitle(product == null ? null : product.getTitle());
        if (product != null && product.getStatus() != null) {
            vo.setProductStatus(product.getStatus().name());
            vo.setProductStatusLabel(product.getStatus().getLabel());
        }

        vo.setReporterId(report.getReporterId());
        vo.setReporterNickname(reporter == null ? null : reporter.getNickname());

        ReportReasonType reasonType = report.getReasonType();
        vo.setReasonType(reasonType == null ? null : reasonType.name());
        vo.setReasonTypeLabel(reasonType == null ? null : reasonType.getLabel());
        vo.setDescription(report.getDescription());

        ReportStatus status = report.getStatus() == null ? ReportStatus.PENDING : report.getStatus();
        vo.setStatus(status.name());
        vo.setStatusLabel(status.getLabel());

        vo.setHandleBy(report.getHandleBy());
        vo.setHandleNote(report.getHandleNote());
        vo.setHandleTime(report.getHandleTime());
        vo.setCreateTime(report.getCreateTime());
        return vo;
    }

    /** 举报原因：非法值 400，不静默映射成 OTHER（否则统计失真、管理员也无从判断） */
    private ReportReasonType parseReasonType(String text) {
        String value = trimToNull(text);
        if (value == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择举报原因");
        }
        for (ReportReasonType type : ReportReasonType.values()) {
            if (type.name().equalsIgnoreCase(value)) {
                return type;
            }
        }
        throw new BusinessException(ResultCode.PARAM_ERROR,
                "reasonType 只能是 FAKE_INFO / PROHIBITED / PRICE_FRAUD / HARASSMENT / OTHER");
    }

    /** 状态筛选：非法值 400（与状态筛选的既有口径一致） */
    private ReportStatus parseStatus(String text) {
        for (ReportStatus status : ReportStatus.values()) {
            if (status.name().equalsIgnoreCase(text)) {
                return status;
            }
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "status 只能是 PENDING / ACCEPTED / REJECTED");
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }

    private String normalizeText(String raw, int maxLength, String label) {
        String text = trimToNull(raw);
        if (text != null && text.length() > maxLength) {
            throw new BusinessException(ResultCode.PARAM_ERROR, label + "不能超过 " + maxLength + " 字");
        }
        return text;
    }
}
