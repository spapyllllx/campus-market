-- ============================================================================
-- 校园智能闲置物品交易与管理系统 —— 数据库脚本与初始化数据（交付合并单文件）
--
-- 本文件由 database/schema.sql + database/init_data.sql 合并而成，已包含
-- database/migrations/ 下 4 个迁移脚本的最终结构（无需再单独执行迁移）：
--   V20261118_01 trade 违约三列 + credit_log
--   V20261118_02 report 举报表
--   V20261119_03 product.product_type + 联合索引
--   V20261120_01 trade_evidence 证据表
--
-- 目标库：campus_market   MySQL 8.0（utf8mb4 / utf8mb4_0900_ai_ci）
-- 端口：以 docker/.env 的 MYSQL_PORT 为准（当前 13481；历史上用过 3308/13308）
--
-- 执行方式（宿主机 Git Bash，按实际端口调整）：
--   mysql -h127.0.0.1 -P13481 -ucampus_app -p campus_market < database/campus_market_all.sql
--
-- 【可重复执行】全部 CREATE DATABASE/TABLE IF NOT EXISTS + INSERT ... ON DUPLICATE
--   主键更新；重复执行只刷新分类名称/排序，不重建表、不丢业务数据。
--   预期结果：15 张表 + 44 条分类（10 个一级 + 34 个二级）。
--
-- 内容顺序：① 建库建表（15 表） ② 基础分类初始化（44 条） ③ 自检查询
-- ============================================================================

-- ============================================================================
-- 校园智能闲置物品交易与管理系统 —— 数据库结构（P1）
--
-- 目标库：campus_market      MySQL 8.0（Docker 容器 campus-market-mysql，宿主机 3308）
--
-- 执行方式（宿主机，Windows Git Bash）：
--   mysql -h127.0.0.1 -P3308 -ucampus_app -p campus_market < database/schema.sql
-- 或在容器内：
--   docker exec -i campus-market-mysql mysql -ucampus_app -p campus_market < database/schema.sql
--
-- 【可重复执行】全部使用 CREATE DATABASE/TABLE IF NOT EXISTS，
--   已存在的表不会被重建或清空，不会丢数据。
--   ⚠️ 若确需彻底重建，请手动 DROP DATABASE 后再执行（本项目不提供自动 DROP）。
--
-- 【命名约定】
--   1. 表名/字段名：小写 snake_case；Java 实体：大驼峰（map-underscore-to-camel-case）
--   2. 主键：BIGINT UNSIGNED AUTO_INCREMENT，统一命名为 id
--   3. 时间：create_time / update_time，DATETIME，由数据库默认值 + MyBatis-Plus 元对象处理器共同保证
--   4. 状态：VARCHAR 枚举字符串（可读、便于课程讲解与排查），取值见 docs/接口契约.md 第四节
--   5. 金额：DECIMAL(10,2)，禁止 FLOAT/DOUBLE
--   6. 逻辑删除：deleted TINYINT，0-正常 1-已删除（MyBatis-Plus @TableLogic）
--      仅 user / category / product / review 四张表启用；
--      关联表与流水表（收藏、图片、消息、交易、审核、日志、信誉）不做逻辑删除，
--      以避免唯一约束失效与统计口径复杂化。
--   7. 外键：使用物理外键 RESTRICT，建表顺序为「父表 → 子表」
--
-- 【表清单（12 张）】
--   1  user             用户
--   2  category         商品分类
--   3  product          商品
--   4  product_image    商品图片
--   5  favorite         收藏
--   6  conversation     沟通会话
--   7  message          会话消息
--   8  trade            交易
--   9  review           交易评价
--  10  user_credit      用户信誉
--  11  product_audit    商品审核记录（含人工复核）
--  12  agent_audit_log  Agent 审核日志（原始输出）
--  13  credit_log       信誉分调整日志（交易违约扣分等非评价类调分）
--  14  report           举报（商品举报：用户提交 → 管理员处理）
--  15  trade_evidence   交易违约/售后证据补充（申报后追加文字+截图，管理员判定参考）
-- ============================================================================

SET NAMES utf8mb4;

CREATE DATABASE IF NOT EXISTS `campus_market`
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE `campus_market`;

-- ============================================================================
-- 1. user 用户表
-- ============================================================================
CREATE TABLE IF NOT EXISTS `user` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  `username`      VARCHAR(50)  NOT NULL                COMMENT '登录账号（唯一）',
  `password`      VARCHAR(100) NOT NULL                COMMENT '密码，BCrypt 哈希，禁止明文',
  `nickname`      VARCHAR(50)  NOT NULL                COMMENT '昵称',
  `role`          VARCHAR(20)  NOT NULL DEFAULT 'USER' COMMENT '角色：USER-普通用户 ADMIN-管理员',
  `avatar`        VARCHAR(255)     NULL                COMMENT '头像URL',
  `phone`         VARCHAR(20)      NULL                COMMENT '手机号（不对外公开展示）',
  `email`         VARCHAR(100)     NULL                COMMENT '邮箱',
  `college`       VARCHAR(100)     NULL                COMMENT '学院',
  `student_no`    VARCHAR(50)      NULL                COMMENT '学号（唯一，可空）',
  `bio`           VARCHAR(255)     NULL                COMMENT '个人简介',
  `status`        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' COMMENT '账号状态：ACTIVE-正常 DISABLED-禁用',
  `deleted`       TINYINT      NOT NULL DEFAULT 0      COMMENT '逻辑删除：0-正常 1-已删除',
  `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_username`   (`username`),
  UNIQUE KEY `uk_user_student_no` (`student_no`),
  KEY `idx_user_role`             (`role`),
  KEY `idx_user_status`           (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户表';

-- ============================================================================
-- 2. category 商品分类表（支持两级：parent_id = 0 表示一级分类）
-- ============================================================================
CREATE TABLE IF NOT EXISTS `category` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '分类ID',
  `name`        VARCHAR(50)  NOT NULL           COMMENT '分类名称',
  `code`        VARCHAR(50)  NOT NULL           COMMENT '分类编码（英文，程序与前端使用，唯一）',
  `parent_id`   BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '父分类ID，0 表示一级分类',
  `icon`        VARCHAR(100)     NULL           COMMENT '图标（Element Plus 图标名或URL）',
  `sort_order`  INT          NOT NULL DEFAULT 0 COMMENT '排序值，小的在前',
  `status`      VARCHAR(20)  NOT NULL DEFAULT 'ENABLED' COMMENT '状态：ENABLED-启用 DISABLED-停用',
  `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-正常 1-已删除',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_category_code`     (`code`),
  KEY `idx_category_parent`         (`parent_id`),
  KEY `idx_category_status_sort`    (`status`, `sort_order`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商品分类表';

-- ============================================================================
-- 3. product 商品表
--    status 取值：DRAFT / PENDING_REVIEW / AI_REVIEWING / APPROVED / REJECTED /
--                 MANUAL_REVIEW / ON_SALE / TRADING / SOLD / OFF_SHELF
--    condition_level 成色：BRAND_NEW / LIKE_NEW / LIGHTLY_USED / WELL_USED / HEAVILY_USED
--    trade_method 交易方式：FACE_TO_FACE / CAMPUS_DELIVERY / EXPRESS
-- ============================================================================
CREATE TABLE IF NOT EXISTS `product` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '商品ID',
  `user_id`         BIGINT UNSIGNED NOT NULL           COMMENT '卖家（发布人）ID',
  `category_id`     BIGINT UNSIGNED NOT NULL           COMMENT '分类ID',
  -- 2026-11-19 求购/需求广场：SALE-出售（价格=售价） / WANT-求购需求（价格=期望价）
  -- 求购帖复用本表与 product_image / 审核 / 会话 / 交易，不新开表（见 migrations/V20261119_03）
  `product_type`    ENUM('SALE','WANT') NOT NULL DEFAULT 'SALE' COMMENT '商品类型：SALE-出售 WANT-求购需求',
  `title`           VARCHAR(100) NOT NULL              COMMENT '商品名称',
  `description`     VARCHAR(2000)  NULL                COMMENT '商品描述',
  `price`           DECIMAL(10,2) NOT NULL             COMMENT '价格：出售=售价，求购=期望价/预算',
  `original_price`  DECIMAL(10,2)   NULL               COMMENT '原价（可空）',
  `condition_level` VARCHAR(20) NOT NULL               COMMENT '成色枚举',
  `trade_method`    VARCHAR(20) NOT NULL               COMMENT '交易方式枚举',
  `trade_location`  VARCHAR(100)    NULL               COMMENT '交易地点（面交时填写）',
  `cover_image`     VARCHAR(255)    NULL               COMMENT '主图URL',
  `status`          VARCHAR(20) NOT NULL DEFAULT 'DRAFT' COMMENT '商品状态枚举',
  `reject_reason`   VARCHAR(500)    NULL               COMMENT '审核拒绝原因',
  `view_count`      INT          NOT NULL DEFAULT 0   COMMENT '浏览数',
  `favorite_count`  INT          NOT NULL DEFAULT 0   COMMENT '收藏数',
  `audit_time`      DATETIME         NULL              COMMENT '最近一次审核完成时间',
  `publish_time`    DATETIME         NULL              COMMENT '上架时间（进入公开市场）',
  `deleted`         TINYINT      NOT NULL DEFAULT 0   COMMENT '逻辑删除：0-正常 1-已删除',
  `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_product_user`            (`user_id`),
  KEY `idx_product_category`        (`category_id`),
  KEY `idx_product_status_publish`  (`status`, `publish_time`),
  KEY `idx_product_type_status`     (`product_type`, `status`, `publish_time`),
  KEY `idx_product_price`           (`price`),
  KEY `idx_product_create_time`     (`create_time`),
  CONSTRAINT `chk_product_price`   CHECK (`price` >= 0),
  CONSTRAINT `fk_product_user`     FOREIGN KEY (`user_id`)     REFERENCES `user`     (`id`),
  CONSTRAINT `fk_product_category` FOREIGN KEY (`category_id`) REFERENCES `category` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商品表';

-- ============================================================================
-- 4. product_image 商品图片表（与主图 cover_image 互为补充，相册用）
-- ============================================================================
CREATE TABLE IF NOT EXISTS `product_image` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '图片ID',
  `product_id`  BIGINT UNSIGNED NOT NULL           COMMENT '商品ID',
  `image_url`   VARCHAR(255) NOT NULL              COMMENT '图片URL',
  `sort_order`  INT          NOT NULL DEFAULT 0    COMMENT '排序值，小的在前',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_pimage_product` (`product_id`, `sort_order`),
  CONSTRAINT `fk_pimage_product` FOREIGN KEY (`product_id`) REFERENCES `product` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商品图片表';

-- ============================================================================
-- 5. favorite 收藏表
--    防重复收藏：唯一约束 uk_favorite_user_product（数据库层兜底，后端仍需校验）
--    取消收藏 = 物理删除本行
-- ============================================================================
CREATE TABLE IF NOT EXISTS `favorite` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '收藏ID',
  `user_id`     BIGINT UNSIGNED NOT NULL           COMMENT '收藏人ID',
  `product_id`  BIGINT UNSIGNED NOT NULL           COMMENT '商品ID',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_favorite_user_product` (`user_id`, `product_id`),
  KEY `idx_favorite_product`            (`product_id`),
  KEY `idx_favorite_user_time`          (`user_id`, `create_time`),
  CONSTRAINT `fk_favorite_user`    FOREIGN KEY (`user_id`)    REFERENCES `user`    (`id`),
  CONSTRAINT `fk_favorite_product` FOREIGN KEY (`product_id`) REFERENCES `product` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商品收藏表';

-- ============================================================================
-- 6. conversation 沟通会话表
--    一个「买家 + 商品」只建立一个会话：唯一约束 uk_conv_product_buyer
-- ============================================================================
CREATE TABLE IF NOT EXISTS `conversation` (
  `id`                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '会话ID',
  `product_id`        BIGINT UNSIGNED NOT NULL           COMMENT '商品ID',
  `buyer_id`          BIGINT UNSIGNED NOT NULL           COMMENT '买家ID',
  `seller_id`         BIGINT UNSIGNED NOT NULL           COMMENT '卖家ID',
  `last_message`      VARCHAR(255)     NULL              COMMENT '最后一条消息摘要',
  `last_message_time` DATETIME         NULL              COMMENT '最后一条消息时间',
  `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conv_product_buyer` (`product_id`, `buyer_id`),
  KEY `idx_conv_buyer_time`          (`buyer_id`, `last_message_time`),
  KEY `idx_conv_seller_time`         (`seller_id`, `last_message_time`),
  CONSTRAINT `fk_conv_product` FOREIGN KEY (`product_id`) REFERENCES `product` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_conv_buyer`   FOREIGN KEY (`buyer_id`)   REFERENCES `user`    (`id`),
  CONSTRAINT `fk_conv_seller`  FOREIGN KEY (`seller_id`)  REFERENCES `user`    (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='沟通会话表';

-- ============================================================================
-- 7. message 会话消息表
-- ============================================================================
CREATE TABLE IF NOT EXISTS `message` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '消息ID',
  `conversation_id` BIGINT UNSIGNED NOT NULL           COMMENT '会话ID',
  `sender_id`       BIGINT UNSIGNED NOT NULL           COMMENT '发送人ID',
  `receiver_id`     BIGINT UNSIGNED NOT NULL           COMMENT '接收人ID',
  `content`         VARCHAR(1000) NOT NULL             COMMENT '消息内容',
  `msg_type`        VARCHAR(20) NOT NULL DEFAULT 'TEXT' COMMENT '消息类型：TEXT-文本 / IMAGE-图片 / SYSTEM-系统',
  `is_read`         TINYINT     NOT NULL DEFAULT 0    COMMENT '是否已读：0-未读 1-已读',
  `create_time`     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发送时间',
  `update_time`     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_message_conv_time`   (`conversation_id`, `create_time`),
  KEY `idx_message_receiver`    (`receiver_id`, `is_read`),
  CONSTRAINT `fk_message_conv`     FOREIGN KEY (`conversation_id`) REFERENCES `conversation` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_message_sender`   FOREIGN KEY (`sender_id`)       REFERENCES `user` (`id`),
  CONSTRAINT `fk_message_receiver` FOREIGN KEY (`receiver_id`)     REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话消息表';

-- ============================================================================
-- 8. trade 交易表
--    表名说明：TRANSACTION 为 SQL 保留字族（MySQL 8 虽可建表，但代码生成器/ORM 易踩坑），
--             故交易域表名定为 trade，实体为 Trade。
--    status 取值：PENDING / ACCEPTED / TRADING / COMPLETED / CANCELLED
--    一致性约束（后端保证）：同一商品同一时刻只能有一笔「进行中」交易；
--    —— MySQL 不支持部分唯一索引，故该约束由后端在发起交易时加锁校验。
-- ============================================================================
CREATE TABLE IF NOT EXISTS `trade` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '交易ID',
  `trade_no`      VARCHAR(32)  NOT NULL               COMMENT '交易编号（对外展示，唯一）',
  `product_id`    BIGINT UNSIGNED NOT NULL            COMMENT '商品ID',
  `buyer_id`      BIGINT UNSIGNED NOT NULL            COMMENT '买家ID',
  `seller_id`     BIGINT UNSIGNED NOT NULL            COMMENT '卖家ID',
  `price`         DECIMAL(10,2) NOT NULL              COMMENT '成交价（下单时商品价快照）',
  `status`        VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT '交易状态枚举',
  `remark`        VARCHAR(255)     NULL               COMMENT '买家留言',
  `cancel_reason` VARCHAR(255)     NULL               COMMENT '取消原因',
  `cancel_type`   ENUM('MUTUAL','BREACH') NOT NULL DEFAULT 'MUTUAL'
                                      COMMENT '取消类型：MUTUAL-协商取消（默认；历史数据即此口径） BREACH-违约取消（管理员确认后扣违约方信誉分）',
  `breach_by`     ENUM('BUYER','SELLER')  NULL      COMMENT '违约方（仅 cancel_type=BREACH 时有值；由申报方指出、管理员最终确认）',
  `breach_reason` VARCHAR(255)     NULL           COMMENT '违约原因 / 申报说明（仅 cancel_type=BREACH 时有值）',
  `pay_status`    VARCHAR(20)  NOT NULL DEFAULT 'UNPAID' COMMENT '支付状态：UNPAID/PAID/REFUNDED（与交易状态机正交，2026-11-18 迭代十）',
  `pay_method`    VARCHAR(20)      NULL           COMMENT '支付方式：WECHAT/ALIPAY/CAMPUS_CARD',
  `pay_no`        VARCHAR(32)      NULL           COMMENT '模拟支付单号',
  `pay_time`      DATETIME         NULL           COMMENT '支付时间',
  `accept_time`   DATETIME         NULL               COMMENT '卖家确认时间',
  `complete_time` DATETIME         NULL               COMMENT '交易完成时间',
  `cancel_time`   DATETIME         NULL               COMMENT '交易取消时间',
  `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_trade_no`          (`trade_no`),
  KEY `idx_trade_buyer_status`      (`buyer_id`, `status`),
  KEY `idx_trade_seller_status`     (`seller_id`, `status`),
  KEY `idx_trade_product`           (`product_id`),
  KEY `idx_trade_status_time`       (`status`, `create_time`),
  CONSTRAINT `chk_trade_price`  CHECK (`price` >= 0),
  CONSTRAINT `fk_trade_product` FOREIGN KEY (`product_id`) REFERENCES `product` (`id`),
  CONSTRAINT `fk_trade_buyer`   FOREIGN KEY (`buyer_id`)   REFERENCES `user`    (`id`),
  CONSTRAINT `fk_trade_seller`  FOREIGN KEY (`seller_id`)  REFERENCES `user`    (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='交易表';

-- ============================================================================
-- 9. review 交易评价表
--    防重复评价：唯一约束 uk_review_trade_reviewer（一个交易 + 一个评价人 只能评一次）
--    防自评 / 防未完成交易评价 / 防伪造：由后端业务校验
-- ============================================================================
CREATE TABLE IF NOT EXISTS `review` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '评价ID',
  `trade_id`     BIGINT UNSIGNED NOT NULL           COMMENT '交易ID',
  `product_id`   BIGINT UNSIGNED NOT NULL           COMMENT '商品ID（冗余，便于按商品查评价）',
  `reviewer_id`  BIGINT UNSIGNED NOT NULL           COMMENT '评价人ID',
  `reviewee_id`  BIGINT UNSIGNED NOT NULL           COMMENT '被评价人ID',
  `rating`       TINYINT     NOT NULL               COMMENT '评分 1~5 星',
  `content`      VARCHAR(500)    NULL               COMMENT '评价内容',
  `images`       VARCHAR(1000)   NULL               COMMENT '晒图URL，JSON数组字符串（最多3张，/api/uploads/ 前缀；2026-11-18 新增）',
  `deleted`      TINYINT     NOT NULL DEFAULT 0    COMMENT '逻辑删除：0-正常 1-已删除',
  `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_review_trade_reviewer` (`trade_id`, `reviewer_id`),
  KEY `idx_review_reviewee`             (`reviewee_id`, `create_time`),
  KEY `idx_review_reviewer`             (`reviewer_id`, `create_time`),
  KEY `idx_review_product`              (`product_id`),
  CONSTRAINT `chk_review_rating` CHECK (`rating` BETWEEN 1 AND 5),
  CONSTRAINT `fk_review_trade`    FOREIGN KEY (`trade_id`)    REFERENCES `trade`   (`id`),
  CONSTRAINT `fk_review_product`  FOREIGN KEY (`product_id`)  REFERENCES `product` (`id`),
  CONSTRAINT `fk_review_reviewer` FOREIGN KEY (`reviewer_id`) REFERENCES `user`    (`id`),
  CONSTRAINT `fk_review_reviewee` FOREIGN KEY (`reviewee_id`) REFERENCES `user`    (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='交易评价表';

-- ============================================================================
-- 10. user_credit 用户信誉表（信誉分唯一权威来源，禁止在 user 表冗余同一字段）
--     信誉分规则（P14 落地）：默认 100，范围 0~100；
--     5星 +2 / 4星 +1 / 3星 0 / 2星 -1 / 1星 -2，仅由后端计算。
-- ============================================================================
CREATE TABLE IF NOT EXISTS `user_credit` (
  `id`               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `user_id`          BIGINT UNSIGNED NOT NULL            COMMENT '用户ID（唯一）',
  `credit_score`     INT         NOT NULL DEFAULT 100    COMMENT '信誉分 0~100',
  `total_trades`     INT         NOT NULL DEFAULT 0      COMMENT '累计交易次数（不含已取消）',
  `completed_trades` INT         NOT NULL DEFAULT 0      COMMENT '完成交易次数',
  `cancelled_trades` INT         NOT NULL DEFAULT 0      COMMENT '取消交易次数',
  `received_reviews` INT         NOT NULL DEFAULT 0      COMMENT '收到的评价数',
  `total_rating`     INT         NOT NULL DEFAULT 0      COMMENT '收到的评分总和（用于算平均分）',
  `good_reviews`     INT         NOT NULL DEFAULT 0      COMMENT '收到的好评数（4~5星）',
  `bad_reviews`      INT         NOT NULL DEFAULT 0      COMMENT '收到的差评数（1~2星）',
  `create_time`      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_credit_user` (`user_id`),
  KEY `idx_credit_score`     (`credit_score`),
  CONSTRAINT `chk_credit_score` CHECK (`credit_score` BETWEEN 0 AND 100),
  CONSTRAINT `fk_credit_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户信誉表';

-- ============================================================================
-- 13. credit_log 信誉分调整日志表
--     评价类调分的事实来源是 review（全量重算直接扫 review）；
--     本表承载「非评价类」调分事实：交易违约扣分（TRANSACTION_BREACH）、
--     管理员人工调整（ADMIN_ADJUST，预留，暂无入口）。
--     user_credit.credit_score = 100 + Σ(review 星级增量) + Σ(credit_log.delta) —— 全量重算口径。
--     防重复扣分：uk_credit_log_ref 保证同一关联对象 + 同一原因只判定一次（服务层先查 + 本键兜底并发）。
-- ============================================================================
CREATE TABLE IF NOT EXISTS `credit_log` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '日志ID',
  `user_id`     BIGINT UNSIGNED NOT NULL            COMMENT '被调分用户ID',
  `reason`      VARCHAR(32)  NOT NULL               COMMENT '调分原因：TRANSACTION_BREACH-交易违约扣分 ADMIN_ADJUST-管理员人工调整（预留）',
  `delta`       INT          NOT NULL               COMMENT '分数增量（正=加分 负=扣分；违约扣分按后端配置 campus.credit.breach-deduction，默认 -5）',
  `ref_type`    VARCHAR(20)      NULL               COMMENT '关联对象类型：TRANSACTION 等；人工调整可为 NULL',
  `ref_id`      BIGINT UNSIGNED  NULL               COMMENT '关联对象ID（ref_type=TRANSACTION 时为交易ID）',
  `remark`      VARCHAR(255)     NULL               COMMENT '备注（对外可读的调分说明）',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '记录时间',
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_credit_log_ref` (`ref_type`, `ref_id`, `reason`),
  KEY `idx_credit_log_user` (`user_id`, `create_time`),
  CONSTRAINT `fk_credit_log_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='信誉分调整日志表（交易违约扣分等非评价类调分的事实来源）';

-- ============================================================================
-- 11. product_audit 商品审核记录表（一次商品审核一条，含人工复核结论）
--     audit_result  ：本次审核结论 PASS / REJECT / MANUAL_REVIEW
--     audit_source  ：结论来源 AI / MANUAL
--     final_result  ：终态结论 PASS / REJECT（人工复核后回填）
-- ============================================================================
CREATE TABLE IF NOT EXISTS `product_audit` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '审核记录ID',
  `product_id`      BIGINT UNSIGNED NOT NULL           COMMENT '商品ID',
  `user_id`         BIGINT UNSIGNED NOT NULL           COMMENT '发布用户ID（冗余，便于后台按人查）',
  `product_title`   VARCHAR(100) NOT NULL              COMMENT '商品名称快照',
  `audit_result`    VARCHAR(20) NOT NULL               COMMENT '审核结论：PASS / REJECT / MANUAL_REVIEW',
  `audit_source`    VARCHAR(20) NOT NULL DEFAULT 'AI'  COMMENT '结论来源：AI / MANUAL',
  `final_result`    VARCHAR(20)     NULL               COMMENT '终态结论：PASS / REJECT（人工复核后回填）',
  `manual_reviewed` TINYINT     NOT NULL DEFAULT 0    COMMENT '是否经过人工复核：0-否 1-是',
  `reviewer_id`     BIGINT UNSIGNED  NULL              COMMENT '人工审核管理员ID',
  `audit_comment`   VARCHAR(500)    NULL               COMMENT '审核意见（拒绝原因 / 复核意见）',
  `audit_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '审核时间',
  `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_paudit_product`       (`product_id`),
  KEY `idx_paudit_result_time`   (`audit_result`, `audit_time`),
  KEY `idx_paudit_manual`        (`manual_reviewed`, `audit_result`),
  KEY `idx_paudit_user`          (`user_id`),
  CONSTRAINT `fk_paudit_product`  FOREIGN KEY (`product_id`)  REFERENCES `product` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_paudit_user`     FOREIGN KEY (`user_id`)     REFERENCES `user`    (`id`),
  CONSTRAINT `fk_paudit_reviewer` FOREIGN KEY (`reviewer_id`) REFERENCES `user`    (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商品审核记录表';

-- ============================================================================
-- 12. agent_audit_log Agent 审核日志表（Agent 每次调用的完整结构化输出）
--     result      ：PASS / REJECT / MANUAL_REVIEW / ERROR（调用失败记 ERROR）
--     risk_score  ：0~100；risk_level：LOW / MEDIUM / HIGH
--     risk_types  ：风险类型标签，逗号分隔字符串
--     reasons     ：审核原因，JSON 数组字符串
--     raw_output  ：Agent 原始输出（完整 JSON），用于复核与追溯
--     调用失败不得默认通过：success=0 时后端须将商品转入 MANUAL_REVIEW
-- ============================================================================
CREATE TABLE IF NOT EXISTS `agent_audit_log` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '日志ID',
  `product_id`    BIGINT UNSIGNED NOT NULL           COMMENT '商品ID',
  `user_id`       BIGINT UNSIGNED NOT NULL           COMMENT '发布用户ID（冗余）',
  `product_title` VARCHAR(100) NOT NULL              COMMENT '商品名称快照',
  `agent_version` VARCHAR(50) NOT NULL DEFAULT 'rule-engine-v1' COMMENT 'Agent 版本号',
  `result`        VARCHAR(20) NOT NULL               COMMENT 'Agent 结论：PASS / REJECT / MANUAL_REVIEW / ERROR',
  `risk_score`    INT         NOT NULL DEFAULT 0    COMMENT '风险分 0~100',
  `risk_level`    VARCHAR(20) NOT NULL DEFAULT 'LOW' COMMENT '风险等级：LOW / MEDIUM / HIGH',
  `risk_types`    VARCHAR(255)    NULL               COMMENT '风险类型标签，逗号分隔',
  `reasons`       TEXT            NULL               COMMENT '审核原因（JSON 数组字符串）',
  `suggestion`    VARCHAR(500)    NULL               COMMENT '处置建议',
  `raw_output`    TEXT            NULL               COMMENT 'Agent 原始输出（完整 JSON）',
  `success`       TINYINT     NOT NULL DEFAULT 1    COMMENT '调用是否成功：1-成功 0-失败',
  `error_message` VARCHAR(500)    NULL               COMMENT '失败信息（success=0 时必填）',
  `duration_ms`   INT             NULL               COMMENT '调用耗时（毫秒）',
  `audit_time`    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '审核时间',
  `create_time`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_agent_product`     (`product_id`),
  KEY `idx_agent_result_time` (`result`, `audit_time`),
  KEY `idx_agent_level`       (`risk_level`, `risk_score`),
  KEY `idx_agent_user`        (`user_id`),
  CONSTRAINT `chk_agent_risk_score` CHECK (`risk_score` BETWEEN 0 AND 100),
  CONSTRAINT `fk_agent_product` FOREIGN KEY (`product_id`) REFERENCES `product` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_agent_user`    FOREIGN KEY (`user_id`)    REFERENCES `user`    (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Agent 审核日志表';

-- ============================================================================
-- 14. report 举报表（2026-11-18 举报功能）
--     与交易违约的区别：违约=交易内不按约履行；举报=商品本身有问题（虚假信息/违禁品/价格欺诈/骚扰）。
--     举报不直接改商品状态，是否下架由管理员处理（ACCEPTED 时服务层置 OFF_SHELF）。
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

-- ============================================================================
-- 15. trade_evidence 交易违约/售后证据补充表（2026-11-20）
--     违约申报后，买卖任一方可追加证据（文字 + ≤3 张截图）；管理员在违约工作台查看。
--     不设 (trade_id,user_id) 唯一键：一方可分多次补，防刷由服务层（每人每交易≤5条）实现。
--     双方会话沟通记录不在此表 —— 复用 message，管理员走 GET /admin/transactions/{id}/messages 只读。
-- ============================================================================
CREATE TABLE IF NOT EXISTS `trade_evidence` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '证据ID',
  `trade_id`    BIGINT UNSIGNED NOT NULL            COMMENT '交易ID',
  `user_id`     BIGINT UNSIGNED NOT NULL            COMMENT '提交人用户ID（必须是交易参与方）',
  `content`     VARCHAR(500)    NOT NULL            COMMENT '证据说明（文字必填，≤500 字）',
  `images`      TEXT            NULL                COMMENT '证据图片 URL JSON 数组（≤3 张）',
  `deleted`     TINYINT     NOT NULL DEFAULT 0      COMMENT '逻辑删除：0-正常 1-已删除',
  `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_evidence_trade` (`trade_id`, `create_time`),
  KEY `idx_evidence_user`  (`user_id`),
  CONSTRAINT `fk_evidence_trade` FOREIGN KEY (`trade_id`) REFERENCES `trade` (`id`),
  CONSTRAINT `fk_evidence_user`  FOREIGN KEY (`user_id`)  REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='交易违约/售后证据补充表（管理员判定参考）';

-- ============================================================================
-- 建表完成。执行 database/init_data.sql 初始化基础分类数据。
-- ============================================================================


-- ============================================================================
-- 第二部分：基础分类初始化数据（44 条，可重复执行）
-- ============================================================================

-- ============================================================================
-- 校园智能闲置物品交易与管理系统 —— 基础分类初始化（P1）
--
-- 前置：先执行 database/schema.sql
-- 执行：mysql -h127.0.0.1 -P3308 -ucampus_app -p campus_market < database/init_data.sql
--
-- 【可重复执行】以 code 唯一键为锚点，使用 INSERT ... ON DUPLICATE KEY UPDATE，
--   重复执行只会刷新名称/排序，不会重复插入、不会破坏已有关联数据。
--
-- 【ID 规划】一级分类 1~10，二级分类 101+（前缀与父分类序号对应，便于阅读）
-- ============================================================================

USE `campus_market`;
SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 一级分类（parent_id = 0）
-- ---------------------------------------------------------------------------
INSERT INTO `category` (`id`, `name`, `code`, `parent_id`, `sort_order`, `status`)
VALUES
  (1,  '图书教材', 'books',       0,  10, 'ENABLED'),
  (2,  '电子数码', 'electronics', 0,  20, 'ENABLED'),
  (3,  '生活日用', 'daily',       0,  30, 'ENABLED'),
  (4,  '服饰鞋包', 'fashion',     0,  40, 'ENABLED'),
  (5,  '运动户外', 'sports',      0,  50, 'ENABLED'),
  (6,  '美妆个护', 'beauty',      0,  60, 'ENABLED'),
  (7,  '文具办公', 'stationery',  0,  70, 'ENABLED'),
  (8,  '家居家电', 'home',        0,  80, 'ENABLED'),
  (9,  '代步出行', 'transport',   0,  90, 'ENABLED'),
  (10, '其他闲置', 'others',      0, 100, 'ENABLED')
AS new
ON DUPLICATE KEY UPDATE
  `name` = new.`name`, `parent_id` = new.`parent_id`,
  `sort_order` = new.`sort_order`, `status` = new.`status`, `deleted` = 0;

-- ---------------------------------------------------------------------------
-- 二级分类
-- ---------------------------------------------------------------------------
INSERT INTO `category` (`id`, `name`, `code`, `parent_id`, `sort_order`, `status`)
VALUES
  -- 图书教材 (1)
  (101, '教材课本', 'textbook',   1,  10, 'ENABLED'),
  (102, '考研考公', 'exam',       1,  20, 'ENABLED'),
  (103, '课外读物', 'reading',    1,  30, 'ENABLED'),
  (104, '笔记资料', 'notes',      1,  40, 'ENABLED'),
  -- 电子数码 (2)
  (111, '手机通讯', 'phone',      2,  10, 'ENABLED'),
  (112, '笔记本电脑', 'laptop',   2,  20, 'ENABLED'),
  (113, '平板电纸书', 'tablet',   2,  30, 'ENABLED'),
  (114, '耳机音响', 'audio',      2,  40, 'ENABLED'),
  (115, '相机摄影', 'camera',     2,  50, 'ENABLED'),
  (116, '数码配件', 'accessory',  2,  60, 'ENABLED'),
  -- 生活日用 (3)
  (121, '洗护清洁', 'cleaning',   3,  10, 'ENABLED'),
  (122, '收纳整理', 'storage',    3,  20, 'ENABLED'),
  (123, '厨具餐具', 'kitchen',    3,  30, 'ENABLED'),
  -- 服饰鞋包 (4)
  (131, '男装', 'menswear',       4,  10, 'ENABLED'),
  (132, '女装', 'womenswear',     4,  20, 'ENABLED'),
  (133, '鞋靴', 'shoes',          4,  30, 'ENABLED'),
  (134, '箱包配饰', 'bag',        4,  40, 'ENABLED'),
  -- 运动户外 (5)
  (141, '球类器材', 'ball',       5,  10, 'ENABLED'),
  (142, '健身器材', 'fitness',    5,  20, 'ENABLED'),
  (143, '骑行装备', 'cycling',    5,  30, 'ENABLED'),
  (144, '户外露营', 'camping',    5,  40, 'ENABLED'),
  -- 美妆个护 (6)
  (151, '护肤', 'skincare',       6,  10, 'ENABLED'),
  (152, '彩妆', 'makeup',         6,  20, 'ENABLED'),
  (153, '美容工具', 'beauty_tools', 6, 30, 'ENABLED'),
  -- 文具办公 (7)
  (161, '笔具', 'pen',            7,  10, 'ENABLED'),
  (162, '笔记本', 'notebook',     7,  20, 'ENABLED'),
  (163, '绘画工具', 'art',        7,  30, 'ENABLED'),
  -- 家居家电 (8)
  (171, '小家电', 'appliance',    8,  10, 'ENABLED'),
  (172, '家具', 'furniture',      8,  20, 'ENABLED'),
  (173, '宿舍装饰', 'decor',      8,  30, 'ENABLED'),
  -- 代步出行 (9)
  (181, '自行车', 'bike',         9,  10, 'ENABLED'),
  (182, '电动车', 'ebike',        9,  20, 'ENABLED'),
  (183, '滑板车', 'scooter',      9,  30, 'ENABLED'),
  -- 其他闲置 (10)
  (191, '其他', 'other',         10,  10, 'ENABLED')
AS new
ON DUPLICATE KEY UPDATE
  `name` = new.`name`, `parent_id` = new.`parent_id`,
  `sort_order` = new.`sort_order`, `status` = new.`status`, `deleted` = 0;

-- ---------------------------------------------------------------------------
-- 自检：一级 10 个，二级 34 个，合计 44
-- SELECT parent_id, COUNT(*) FROM category WHERE deleted = 0 GROUP BY parent_id;
-- ---------------------------------------------------------------------------

-- ============================================================================
-- 第三部分：自检（只读，执行后应看到 15 张表 / 44 条分类）
-- ============================================================================
-- SELECT COUNT(*) AS table_count FROM information_schema.tables
--   WHERE table_schema='campus_market' AND table_type='BASE TABLE';   -- 预期 15
-- SELECT parent_id, COUNT(*) AS cnt FROM category WHERE deleted=0 GROUP BY parent_id;
--   -- 预期：parent_id=0 → 10；其余 9 个一级分类各 3~6 条，合计 34
-- ============================================================================
-- 交付合并单文件 END
-- ============================================================================
