package com.campus.market.dto;

import com.campus.market.enums.AuditResult;
import com.campus.market.enums.AuditSource;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.RiskLevel;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 待复核列表元素 —— {@code GET /admin/audits/pending} 的返回元素（P9 新增，接口契约 §8.8.2）。
 *
 * <p>这是管理员「审核工作台」的主视图：一件卡在 {@code MANUAL_REVIEW} 的商品，
 * 连同<b>它为什么被转人工</b>一起摆出来 ——
 * 商品信息（管理员要独立判断名称/描述/分类是否匹配）+ 卖家信息（信誉分是重要旁证）
 * + 最近一次审核结论与风险明细（AI 说了什么）+ 最近一次审核器的调用元信息
 * （{@code agentVersion / success / errorMessage / durationMs}，
 * 用于区分"规则拿不准"与"审核器坏了"这两种完全不同的转人工原因，§5.3）。
 *
 * <p><b>两组字段的来源不同，别混</b>：
 * <ul>
 *   <li>{@code auditResult / auditSource / auditComment} ← 最近一次 {@code product_audit}；
 *   <li>风险明细与调用元信息 ← 最近一次 {@code agent_audit_log}（{@code product_audit} 表里没有风险分）。</li>
 * </ul>
 * 任一侧缺行时对应字段为 null / 空数组，**列表接口不因此报错**（容错历史数据）。
 *
 * <p>枚举一律<b>成对返回</b>（原值 + 中文文案），前端不得自行翻译（总指令第二十七条）；
 * 风险等级由后端按阈值判定，前端只展示。
 */
@Data
public class AdminAuditItemVO {

    // ---------------- 商品 ----------------

    private Long productId;

    private String title;

    private String coverImage;

    private BigDecimal price;

    private String categoryName;

    /** 商品状态（恒为 MANUAL_REVIEW，枚举成对返回便于前端展示与断言） */
    private ProductStatus status;

    private String statusLabel;

    /** 商品当前拒绝原因（复核中的商品通常为 null） */
    private String rejectReason;

    /** <b>进入复核的时间</b>（= {@code product.audit_time}），列表按它倒序 */
    private LocalDateTime auditTime;

    private LocalDateTime createTime;

    // ---------------- 卖家 ----------------

    private Long sellerId;

    private String sellerNickname;

    /** 卖家信誉分；无 {@code user_credit} 记录时为 null（前端显示 "-"） */
    private Integer sellerCreditScore;

    // ---------------- 最近一次审核结论（product_audit） ----------------

    private AuditResult auditResult;

    private String auditResultLabel;

    private AuditSource auditSource;

    private String auditSourceLabel;

    /** 最近一次结论的中文摘要（{@code product_audit.audit_comment}） */
    private String auditComment;

    // ---------------- 最近一次审核器调用（agent_audit_log） ----------------

    private String agentVersion;

    private Integer riskScore;

    private RiskLevel riskLevel;

    private String riskLevelLabel;

    /** 风险类型标签（库里逗号分隔串 → 数组返回） */
    private List<String> riskTypes = new ArrayList<>();

    /** 审核原因（库里 JSON 数组串 → 数组返回） */
    private List<String> reasons = new ArrayList<>();

    private String suggestion;

    /** 最近一次 Agent 调用是否成功（1/0）；0 = 审核器异常转人工 */
    private Integer success;

    private String errorMessage;

    private Integer durationMs;
}
