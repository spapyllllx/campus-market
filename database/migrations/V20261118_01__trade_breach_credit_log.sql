-- ============================================================================
-- 迁移：交易违约与售后处理（L1）—— 2026-11-18
-- 内容：
--   1) trade 新增违约三列：cancel_type / breach_by / breach_reason
--      历史数据随 DEFAULT 'MUTUAL' 生效，不回填、不改任何已有行；
--   2) 新建 credit_log 信誉分调整日志表（事实表，纳入信誉全量重算）。
-- 说明：任务书假设 "credit_log 已预留"，实际库中并无此表（P14 只建了 user_credit），
--      故本迁移按任务书字段规格首次建表；唯一键 uk_credit_log_ref 保证
--      "同一交易违约只判定一次（防重复扣分）" 在 DB 层兜底。
-- ============================================================================

-- 1) trade 违约三列
ALTER TABLE `trade`
  ADD COLUMN `cancel_type`   ENUM('MUTUAL','BREACH') NOT NULL DEFAULT 'MUTUAL'
    COMMENT '取消类型：MUTUAL-协商取消（默认；历史数据即此口径） BREACH-违约取消（管理员确认后扣违约方信誉分）'
    AFTER `cancel_reason`,
  ADD COLUMN `breach_by`     ENUM('BUYER','SELLER')  NULL
    COMMENT '违约方（仅 cancel_type=BREACH 时有值；由申报方指出、管理员最终确认）'
    AFTER `cancel_type`,
  ADD COLUMN `breach_reason` VARCHAR(255)            NULL
    COMMENT '违约原因 / 申报说明（仅 cancel_type=BREACH 时有值）'
    AFTER `breach_by`;

-- 2) credit_log 信誉分调整日志表
CREATE TABLE IF NOT EXISTS `credit_log` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '日志ID',
  `user_id`     BIGINT UNSIGNED NOT NULL            COMMENT '被调分用户ID',
  `reason`      VARCHAR(32)  NOT NULL               COMMENT '调分原因：TRANSACTION_BREACH-交易违约扣分 ADMIN_ADJUST-管理员人工调整（预留，暂无入口）',
  `delta`       INT          NOT NULL               COMMENT '分数增量（正=加分 负=扣分；违约扣分按后端配置 campus.credit.breach-deduction，默认 -5）',
  `ref_type`    VARCHAR(20)      NULL               COMMENT '关联对象类型：TRANSACTION 等；人工调整可为 NULL',
  `ref_id`      BIGINT UNSIGNED  NULL               COMMENT '关联对象ID（ref_type=TRANSACTION 时为交易ID）',
  `remark`      VARCHAR(255)     NULL               COMMENT '备注（对外可读的调分说明）',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '记录时间',
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  -- 同一关联对象 + 同一原因只允许一条调整记录：交易违约判定一次后不可重复扣分（服务层先查 + 本键兜底并发）
  UNIQUE KEY `uk_credit_log_ref` (`ref_type`, `ref_id`, `reason`),
  KEY `idx_credit_log_user` (`user_id`, `create_time`),
  CONSTRAINT `fk_credit_log_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='信誉分调整日志表（违约扣分等非评价类调分的事实来源）';
