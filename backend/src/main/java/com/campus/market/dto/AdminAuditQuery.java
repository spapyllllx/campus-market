package com.campus.market.dto;

import com.campus.market.common.PageQuery;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.AuditSource;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理员审核工作台查询入参 —— P9（接口契约 §8.8.2 / §8.8.3）。
 *
 * <p>一个入参对象服务两个列表接口，字段按<b>使用方</b>分组标注：
 * <ul>
 *   <li>{@code /admin/audits/pending}（待复核队列）：只用 {@link #keyword}（按商品标题模糊匹配）；</li>
 *   <li>{@code /admin/audits/history}（审核历史）：用 {@link #auditResult} / {@link #auditSource} /
 *       {@link #manualReviewed} / {@link #keyword}（按 {@code product_audit.product_title} 快照模糊匹配）。</li>
 * </ul>
 *
 * <p>之所以不拆成两个入参类：字段完全同形，拆开后两个类会同步腐烂；
 * 而"同一个参数在两个接口上语义略有差异"这件事写在这里比写在两个类里更不容易漏。
 * 未传的筛选条件一律<b>不参与</b> WHERE（而不是当成"等于 null"），这是本项目的既有惯例（同 {@code ProductQuery}）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AdminAuditQuery extends PageQuery {

    /** 关键词（两个接口都用；各自匹配的列见类注释） */
    private String keyword;

    /** 审核结论筛选（仅 history）：PASS / REJECT / MANUAL_REVIEW */
    private AuditResult auditResult;

    /** 结论来源筛选（仅 history）：AI / MANUAL */
    private AuditSource auditSource;

    /** 是否经人工复核筛选（仅 history）：1-已经人工复核 / 0-未经人工复核 */
    private Integer manualReviewed;
}
