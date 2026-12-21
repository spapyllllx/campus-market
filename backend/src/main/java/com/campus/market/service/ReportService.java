package com.campus.market.service;

import com.campus.market.common.PageResult;
import com.campus.market.dto.AdminReportQuery;
import com.campus.market.dto.ReportCreateRequest;
import com.campus.market.dto.ReportHandleRequest;
import com.campus.market.dto.ReportVO;

/**
 * 举报服务 —— 举报功能（2026-11-18，接口契约 §8.15）。
 *
 * <p><b>两条链路、两种处置</b>：
 * <ul>
 *   <li><b>交易违约</b>（{@code trade.cancel_type=BREACH}）：交易内不按约履行 → 管理员确认 → 扣信誉分；</li>
 *   <li><b>举报</b>（本服务）：商品本身有问题（虚假信息 / 违禁品 / 价格欺诈 / 骚扰）→ 管理员处理 →
 *       成立则商品下架，不成立则保留。</li>
 * </ul>
 *
 * <p><b>举报不直接改商品状态</b>：{@link #create} 只落一条 {@code PENDING} 记录；
 * 是否下架由 {@link #handle} 决定 —— 否则任何人都能一键下架别人的商品。
 *
 * <p><b>防刷</b>：同一人对同一商品只能举报一次（服务层先查 + DB 唯一键兜底，重复 409）。
 */
public interface ReportService {

    /**
     * 提交商品举报（登录用户）。
     *
     * <p>硬校验：商品须存在（410）；不能举报自己发布的商品（403）；
     * 同一商品同一人重复举报（409）；{@code reasonType} 非法（400）。
     * 提交后状态恒为 {@code PENDING}，**不改变商品状态**。
     *
     * @param request 举报入参（商品ID + 原因类型 + 补充说明）
     * @return 新建的举报记录
     */
    ReportVO create(ReportCreateRequest request);

    /**
     * 管理员举报列表（分页，创建时间倒序）。可按 {@code status} / {@code reasonType} 筛。
     *
     * @param query 查询条件（均可选）
     * @return 分页结果
     */
    PageResult<ReportVO> adminList(AdminReportQuery query);

    /**
     * 管理员处理举报。
     *
     * <p>{@code ACCEPT} → 记录置 {@code ACCEPTED} 并把商品下架（{@code OFF_SHELF}，仅当当前状态允许）；
     * {@code REJECT} → 记录置 {@code REJECTED}，商品状态不动。
     * 只有 {@code PENDING} 可被处理，重复处理 409（处理结果要能作为事后追溯依据，不能反复翻转）。
     *
     * @param reportId 举报ID
     * @param request  处理动作 + 备注
     * @return 处理后的举报记录（含商品最新状态）
     */
    ReportVO handle(Long reportId, ReportHandleRequest request);
}
