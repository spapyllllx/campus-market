package com.campus.market.service;

import com.campus.market.dto.AdminStatsVO;

/**
 * 管理员统计服务 —— P15（接口契约 §8.13）。
 *
 * <p><b>只读聚合</b>：本服务不做任何写入，不碰审核链路 / 交易链路 / 信誉重算的写路径；
 * 全部数字由后端聚合 SQL（COUNT / AVG / 分档条件计数）算好，前端零聚合。
 *
 * <p>纪律（契约 §8.13.3）：禁止把全表拉到内存数、禁止 N+1、禁止静态数字；
 * 零 DDL；不做时间维度、缓存与快照（P16 / 演示优化再议）。
 */
public interface AdminStatsService {

    /**
     * 平台数据总览（一次返回全部统计卡片数据）。
     *
     * @return 统计总览 VO；无数据的计数为 0、平均值为 null
     */
    AdminStatsVO getOverview();
}
