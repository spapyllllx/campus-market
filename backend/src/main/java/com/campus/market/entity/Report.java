package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.ReportReasonType;
import com.campus.market.enums.ReportStatus;
import com.campus.market.enums.ReportTargetType;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 举报实体 —— 表 report（举报功能，2026-11-18 新建）。
 *
 * <p><b>与交易违约的分工</b>：
 * <ul>
 *   <li>违约（trade.cancel_type=BREACH）：交易内不按约履行 —— 放鸽子、反悔、货不对板，走管理员扣信誉分；</li>
 *   <li>举报（本表）：<b>商品本身有问题</b> —— 虚假信息、违禁品、价格欺诈、骚扰，走管理员下架/驳回。</li>
 * </ul>
 *
 * <p><b>举报不直接改商品状态</b>：提交只落一条 PENDING 记录，是否下架由管理员处理
 * （{@code ACCEPTED} 时服务层把商品置 {@code OFF_SHELF}）—— 否则任何人都能一键下架别人的商品。
 *
 * <p><b>防刷举报</b>：唯一键 {@code uk_report_reporter_target(reporter_id, target_type, target_id)}
 * 保证"同一人对同一商品只能举报一次"，撞键按 409 拒绝（服务层先查 + DB 兜底）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("report")
public class Report extends BaseEntity {

    /** 举报人用户ID */
    private Long reporterId;

    /** 举报对象类型（当前仅 {@link ReportTargetType#PRODUCT}） */
    private ReportTargetType targetType;

    /** 举报对象ID（target_type=PRODUCT 时为商品ID） */
    private Long targetId;

    /** 举报原因类型 */
    private ReportReasonType reasonType;

    /** 补充说明（举报人填写，≤500 字） */
    private String description;

    /** 处理状态 */
    private ReportStatus status;

    /** 处理人（管理员）用户ID */
    private Long handleBy;

    /** 处理时间 */
    private LocalDateTime handleTime;

    /** 处理备注（管理员填写，≤255 字） */
    private String handleNote;

    @TableLogic
    private Integer deleted;
}
