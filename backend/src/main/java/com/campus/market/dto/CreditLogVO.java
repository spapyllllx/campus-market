package com.campus.market.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 信誉分变动明细条目（2026-11-19，spapy 要求新增）。
 *
 * <p>两条来源合并成一条时间线：
 * <ul>
 *   <li>{@code source=REVIEW} —— 收到的交易评价带来的加减分（按现行规则 5★+2 / 4★+1 / 3★0 / 2★-1 / 1★-2
 *       即时推导，**不是**历史快照；评价被编辑/删除后按最新状态展示，与信誉分"全量重算"口径一致）；</li>
 *   <li>{@code source=CREDIT_LOG} —— {@code credit_log} 事实表里的非评价类调分
 *       （目前只有交易违约扣分 {@code TRANSACTION_BREACH}；{@code ADMIN_ADJUST} 为预留）。</li>
 * </ul>
 *
 * <p>隐私口径：本 VO 只暴露给**本人或管理员**（接口层 {@code requireSelfOrAdmin}），
 * 评价内容本身是交易双方的公开信息，但聚合到一起的调分台账不给旁人翻。
 */
@Data
public class CreditLogVO {

    /** 来源取值：交易评价加减分 */
    public static final String SOURCE_REVIEW = "REVIEW";

    /** 来源取值：非评价类调分（credit_log 事实表） */
    public static final String SOURCE_CREDIT_LOG = "CREDIT_LOG";

    /** 关联对象类型取值：评价 */
    public static final String REF_TYPE_REVIEW = "REVIEW";

    /** 来源：REVIEW-交易评价加减分 / CREDIT_LOG-非评价类调分（违约扣分等） */
    private String source;

    /** 来源中文：交易评价 / 交易违约扣分 / 管理员调整 */
    private String sourceLabel;

    /** 分数增量（正=加分，负=扣分，0=中性） */
    private Integer delta;

    /** 评价星级（source=REVIEW 时 1~5，其余为 null） */
    private Integer rating;

    /** 说明文案（评价=评语摘录；违约=备注；展示用，不含管理口径字段） */
    private String description;

    /** 关联对象类型：REVIEW / TRANSACTION（便于前端跳转） */
    private String refType;

    /** 关联对象 ID（评价ID / 交易ID） */
    private Long refId;

    private LocalDateTime createTime;
}
