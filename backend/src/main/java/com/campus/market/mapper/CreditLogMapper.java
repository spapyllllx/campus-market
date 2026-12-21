package com.campus.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.market.entity.CreditLog;

/**
 * 信誉分调整日志 Mapper —— 表 credit_log（2026-11-18 新建）。
 *
 * <p>单表 CRUD 即够用：写入（违约扣分 / 预留的人工调整）与按用户汇总 delta（全量重算）。
 */
public interface CreditLogMapper extends BaseMapper<CreditLog> {
}
