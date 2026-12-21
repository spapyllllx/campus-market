package com.campus.market.controller;

import com.campus.market.common.Result;
import com.campus.market.dto.ReportCreateRequest;
import com.campus.market.dto.ReportVO;
import com.campus.market.service.ReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 举报接口（用户侧）—— 举报功能（2026-11-18，接口契约 §8.15）。
 *
 * <p>当前只做商品举报：{@code POST /reports}。
 * <b>提交后不改变商品状态</b>，只落一条 PENDING 记录等管理员处理 —— 举报入口不能被当成
 * "一键下架别人的商品"。管理员处理见 {@link AdminReportController}。
 */
@RestController
@RequestMapping("/reports")
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;

    /**
     * 举报商品（登录用户）。
     * <pre>POST /api/reports  body: {"productId": 34, "reasonType": "FAKE_INFO", "description": "..."}</pre>
     * 返回 {@link ReportVO}（含 {@code status=PENDING} 与中文标签）。
     * 不能举报自己的商品（403）；同一商品重复举报（409）；商品不存在（410）。
     */
    @PostMapping
    public Result<ReportVO> create(@RequestBody ReportCreateRequest request) {
        return Result.ok("举报已提交，等待管理员处理", reportService.create(request));
    }
}
