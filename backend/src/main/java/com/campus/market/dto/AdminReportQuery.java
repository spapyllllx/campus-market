package com.campus.market.dto;

import com.campus.market.common.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理员举报列表查询入参 —— 举报功能（2026-11-18）。
 *
 * <p>两个可选筛选项，都不传 = 全部（创建时间倒序）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AdminReportQuery extends PageQuery {

    /** 处理状态枚举名：PENDING / ACCEPTED / REJECTED */
    private String status;

    /** 举报原因类型枚举名 */
    private String reasonType;
}
