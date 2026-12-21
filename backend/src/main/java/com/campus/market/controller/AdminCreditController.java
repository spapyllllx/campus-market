package com.campus.market.controller;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.entity.CreditLog;
import com.campus.market.mapper.CreditLogMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理员 - 信誉分调整日志查询（2026-11-18 违约与售后处理 L1）。
 *
 * <p>违约演示链路的最后一步：「credit_log 可查」。管理员可按用户 / 关联对象过滤，
 * 例如查某笔交易的违约扣分记录：{@code GET /api/admin/credit-logs?refType=TRANSACTION&refId=42}。
 *
 * <p>仅管理员可查（{@code /admin/**} hasRole + {@code requireAdmin()} 双保险）；
 * 普通用户在自己的信誉明细（GET /users/{id}/credit）里看分数与统计，
 * 不暴露 credit_log 原始行（remark 属管理口径）。
 */
@RestController
@RequestMapping("/admin/credit-logs")
@RequiredArgsConstructor
public class AdminCreditController {

    private final CreditLogMapper creditLogMapper;

    /**
     * 信誉分调整日志列表（分页，创建时间倒序）。
     * <pre>GET /api/admin/credit-logs?userId=7&amp;refType=TRANSACTION&amp;refId=42&amp;pageNum=1&amp;pageSize=10</pre>
     * 三个过滤条件均可选、可叠加；refType 取值见 {@code CreditLog} 常量（如 TRANSACTION）。
     */
    @GetMapping
    public Result<PageResult<CreditLog>> list(PageQuery page,
                                              @RequestParam(required = false) Long userId,
                                              @RequestParam(required = false) String refType,
                                              @RequestParam(required = false) Long refId) {
        SecurityUtils.requireAdmin();
        LambdaQueryWrapper<CreditLog> wrapper = new LambdaQueryWrapper<>();
        if (userId != null) {
            wrapper.eq(CreditLog::getUserId, userId);
        }
        if (refType != null && !refType.isBlank()) {
            wrapper.eq(CreditLog::getRefType, refType.trim());
        }
        if (refId != null) {
            wrapper.eq(CreditLog::getRefId, refId);
        }
        long total = creditLogMapper.selectCount(wrapper);
        if (total == 0) {
            return Result.ok(PageResult.empty(page.getPageNum(), page.getPageSize()));
        }
        long offset = (page.getPageNum() - 1) * page.getPageSize();
        List<CreditLog> list = creditLogMapper.selectList(wrapper
                .orderByDesc(CreditLog::getCreateTime)
                .orderByDesc(CreditLog::getId)
                .last("LIMIT " + offset + ", " + page.getPageSize()));
        return Result.ok(new PageResult<>(list, total, page.getPageNum(), page.getPageSize()));
    }
}
