package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 信誉分调整日志实体 —— 表 credit_log（违约与售后处理 L1，2026-11-18 新建）。
 *
 * <p><b>定位：非评价类调分的"事实表"</b>。评价类调分的事实来源是 {@code review}（全量重算直接扫），
 * 本表承载交易违约扣分（{@code TRANSACTION_BREACH}）与管理员人工调整（{@code ADMIN_ADJUST}，预留）。
 *
 * <p><b>全量重算口径</b>（与 {@code CreditService} 的设计一致，不搞增量累加）：
 * {@code user_credit.credit_score = 100 + Σ(review 星级增量) + Σ(credit_log.delta)}。
 * 因此本表写入后**不需要**再单独改分数 —— 重算自然会算进来，幂等、可自愈。
 *
 * <p><b>防重复扣分</b>：唯一键 {@code uk_credit_log_ref (ref_type, ref_id, reason)}，
 * 同一交易同一原因只允许一条记录 —— "同一交易违约只判定一次"在 DB 层兜底
 * （服务层先查 + 本键兜住并发窗口，撞键按 409 拒绝）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("credit_log")
public class CreditLog extends BaseEntity {

    // ---------------- 原因与关联对象的常量（预留 ADMIN_ADJUST，暂无写入入口） ----------------

    /** reason：交易违约扣分（管理员确认违约后写入） */
    public static final String REASON_TRANSACTION_BREACH = "TRANSACTION_BREACH";

    /** reason：管理员人工调整（预留，暂无接口） */
    public static final String REASON_ADMIN_ADJUST = "ADMIN_ADJUST";

    /** ref_type：关联对象是交易（ref_id = 交易ID） */
    public static final String REF_TYPE_TRANSACTION = "TRANSACTION";

    /** 被调分用户ID */
    private Long userId;

    /** 调分原因：{@link #REASON_TRANSACTION_BREACH} / {@link #REASON_ADMIN_ADJUST} */
    private String reason;

    /** 分数增量（正=加分，负=扣分；违约扣分为负值，实际大小由后端配置决定） */
    private Integer delta;

    /** 关联对象类型（如 {@link #REF_TYPE_TRANSACTION}；人工调整可为 null） */
    private String refType;

    /** 关联对象ID */
    private Long refId;

    /** 备注（对外可读的调分说明） */
    private String remark;
}
