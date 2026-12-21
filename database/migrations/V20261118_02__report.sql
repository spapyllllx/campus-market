-- ============================================================================
-- V20261118_02 —— 商品举报（2026-11-18 举报功能）
--
-- 背景：违约模块只覆盖「交易内」的违约（买家/卖家不按约履行），
--       而「商品本身有问题」（虚假信息、违禁品、价格欺诈、骚扰）需要另一条举报通道。
--       本表是这条通道的事实表：用户提交 → 管理员处理（通过=商品下架 / 驳回=保留）。
--
-- 设计要点：
--   1) target_type 预留枚举，当前只有 PRODUCT（用户举报用户走 conversation 投诉，暂不落此表）；
--   2) uk_report_reporter_target 保证「同一人对同一商品只能举报一次」——
--      防止刷举报把某个卖家淹掉；不同用户各自可举报，多人举报本身是管理员判断的依据；
--   3) 举报**不直接改商品状态**：是否下架由管理员处理（ACCEPTED 时服务层置 OFF_SHELF），
--      避免"谁都能一键下架别人的商品"；
--   4) deleted 逻辑删除列与全库一致（MyBatis-Plus @TableLogic）。
-- ============================================================================

CREATE TABLE IF NOT EXISTS `report` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '举报ID',
  `reporter_id`  BIGINT UNSIGNED NOT NULL            COMMENT '举报人用户ID',
  `target_type`  ENUM('PRODUCT')  NOT NULL DEFAULT 'PRODUCT' COMMENT '举报对象类型（当前仅 PRODUCT）',
  `target_id`    BIGINT UNSIGNED NOT NULL            COMMENT '举报对象ID（target_type=PRODUCT 时为商品ID）',
  `reason_type`  ENUM('FAKE_INFO','PROHIBITED','PRICE_FRAUD','HARASSMENT','OTHER') NOT NULL
                                                     COMMENT '举报原因类型：FAKE_INFO-虚假信息 PROHIBITED-违禁品 PRICE_FRAUD-价格欺诈 HARASSMENT-骚扰辱骂 OTHER-其他',
  `description`  VARCHAR(500)    NULL                COMMENT '补充说明（举报人填写）',
  `status`       ENUM('PENDING','ACCEPTED','REJECTED') NOT NULL DEFAULT 'PENDING'
                                                     COMMENT '处理状态：PENDING-待处理 ACCEPTED-举报成立（商品已下架） REJECTED-举报不成立',
  `handle_by`    BIGINT UNSIGNED NULL                COMMENT '处理人（管理员）用户ID',
  `handle_time`  DATETIME        NULL                COMMENT '处理时间',
  `handle_note`  VARCHAR(255)    NULL                COMMENT '处理备注',
  `deleted`      TINYINT     NOT NULL DEFAULT 0      COMMENT '逻辑删除：0-正常 1-已删除',
  `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_report_reporter_target` (`reporter_id`, `target_type`, `target_id`),
  KEY `idx_report_status`  (`status`, `create_time`),
  KEY `idx_report_target`  (`target_type`, `target_id`),
  CONSTRAINT `chk_report_target_type` CHECK (`target_type` = 'PRODUCT'),
  CONSTRAINT `fk_report_reporter` FOREIGN KEY (`reporter_id`) REFERENCES `user` (`id`),
  CONSTRAINT `fk_report_handler`  FOREIGN KEY (`handle_by`)   REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='举报表（商品举报）';
