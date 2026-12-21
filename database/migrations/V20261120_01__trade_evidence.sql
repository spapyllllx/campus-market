-- ============================================================================
-- V20261120_01__trade_evidence.sql  交易违约/售后证据补充表（2026-11-20）
--
-- 背景（spapy：管理后台违约处理要能看到更多证据 / 双方沟通记录）：
--   违约申报原本只有 breach_reason 一段文字，管理员判定时缺少补充材料。
--   本表让买卖任一方在申报后追加「证据说明 + 截图」，管理员在违约工作台直接查看；
--   双方此前的会话沟通记录不走本表（复用 message 表，管理员走 /admin/transactions/{id}/messages 只读查看）。
--
-- 与举报表（report）同套路：逻辑删除、FK、索引、时间字段。
-- 证据不参与信誉计算，仅作为管理员判定参考；确认/驳回语义不受影响。
-- ============================================================================

CREATE TABLE IF NOT EXISTS `trade_evidence` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '证据ID',
  `trade_id`    BIGINT UNSIGNED NOT NULL            COMMENT '交易ID',
  `user_id`     BIGINT UNSIGNED NOT NULL            COMMENT '提交人用户ID（必须是交易参与方）',
  `content`     VARCHAR(500)    NOT NULL            COMMENT '证据说明（文字必填，≤500 字）',
  `images`      TEXT            NULL                COMMENT '证据图片 URL JSON 数组（≤3 张，经 POST /products/images 上传拿本站地址）',
  `deleted`     TINYINT     NOT NULL DEFAULT 0      COMMENT '逻辑删除：0-正常 1-已删除',
  `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_evidence_trade` (`trade_id`, `create_time`),
  KEY `idx_evidence_user`  (`user_id`),
  CONSTRAINT `fk_evidence_trade` FOREIGN KEY (`trade_id`) REFERENCES `trade` (`id`),
  CONSTRAINT `fk_evidence_user`  FOREIGN KEY (`user_id`)  REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='交易违约/售后证据补充表（管理员判定参考）';

-- 说明：不设 (trade_id, user_id) 唯一键 —— 一方可以分多次补证据；
-- 防刷由服务层限制（同一人对同一交易最多 5 条）实现，避免"想补充一条说明还得合并进旧记录"的别扭交互。
