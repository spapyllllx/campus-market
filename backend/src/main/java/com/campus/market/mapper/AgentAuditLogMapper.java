package com.campus.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.market.entity.AgentAuditLog;

/**
 * Agent审核日志 Mapper —— 表 agent_audit_log。
 *
 * <p>继承 BaseMapper 即获得单表 CRUD（insert / selectById / updateById / deleteById /
 * selectList / selectPage 等），无需任何 XML。逻辑删除字段会自动拼接到 WHERE 条件中。
 *
 * <p>复杂查询（关键词搜索、多条件筛选、后台统计）后续在 resources/mapper/AgentAuditLogMapper.xml
 * 中手写 SQL，或直接用 QueryWrapper / LambdaQueryWrapper 组装。
 */
public interface AgentAuditLogMapper extends BaseMapper<AgentAuditLog> {
}
