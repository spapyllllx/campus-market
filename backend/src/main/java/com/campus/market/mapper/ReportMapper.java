package com.campus.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.market.entity.Report;

/**
 * 举报 Mapper —— 表 report（举报功能，2026-11-18）。
 *
 * <p>继承 BaseMapper 即获得单表 CRUD；逻辑删除字段 {@code deleted} 由 {@code @TableLogic}
 * 自动拼进 WHERE（selectById / selectList 都只会命中未删除行）。
 */
public interface ReportMapper extends BaseMapper<Report> {
}
