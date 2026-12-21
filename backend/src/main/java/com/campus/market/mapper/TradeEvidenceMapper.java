package com.campus.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.market.entity.TradeEvidence;
import org.apache.ibatis.annotations.Mapper;

/** 交易违约/售后证据补充 Mapper（2026-11-20）。MyBatis-Plus 通用方法足够，无自定义 SQL。 */
@Mapper
public interface TradeEvidenceMapper extends BaseMapper<TradeEvidence> {
}
