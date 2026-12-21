-- ============================================================================
-- V20261119_03 —— 求购/需求广场：product.product_type（2026-11-19）
--
-- 背景：系统此前只有「出售」这一面（卖家发布商品 → 审核 → 广场 → 交易）。
--       求购需求（"我想收一台二手显示器，预算 300"）没有发布入口，只能混在聊天群里，
--       于是「需求驱动」的交易链路整条缺失。本迁移给商品表加一个类型维度，
--       让「求购帖」复用现有 product / product_image / 审核 / 会话 / 交易 全部基础设施。
--
-- 设计要点：
--   1) **不新建表**：求购帖与出售帖在字段上完全同构（标题/描述/分类/价格/成色/交易方式/图片），
--      差异只有「价格语义」与「谁发起交易」。为它单开一张表会造成审核、搜索、收藏、
--      会话、交易五处各写两份，长期必然漂移；
--   2) **历史数据默认 SALE，不回填**：DEFAULT 'SALE' 让存量 25 条商品语义不变；
--   3) 用 MySQL ENUM（与 report 表同风格）而不是 VARCHAR：类型只有两个合法值，
--      交给数据库守一道，能挡住"手写 SQL 塞进 WANTED/BUY"这类脏数据；
--   4) 新增联合索引 (product_type, status, publish_time)：广场的两个 tab 恒定带
--      type + status 过滤，原来的 idx_product_status_publish 用不上 type 这一列。
--
-- 幂等性：ADD COLUMN 在 MySQL 8.0 不支持 IF NOT EXISTS，**只执行一次**；
--         重复执行会报 1060 Duplicate column name（这本身是安全的失败，不会改坏数据）。
-- 回滚：ALTER TABLE `product` DROP INDEX `idx_product_type_status`, DROP COLUMN `product_type`;
--       （注意：回滚会丢掉求购帖的类型标记，它们会被当成普通出售帖留在市场里）
-- ============================================================================

USE `campus_market`;

ALTER TABLE `product`
  ADD COLUMN `product_type` ENUM('SALE','WANT') NOT NULL DEFAULT 'SALE'
      COMMENT '商品类型：SALE-出售（价格=售价） WANT-求购需求（价格=期望价/预算）'
      AFTER `category_id`,
  ADD KEY `idx_product_type_status` (`product_type`, `status`, `publish_time`);

-- 校验：存量数据必须全部落 SALE（求购帖测试数据不该在迁移里出现）
-- SELECT product_type, COUNT(*) FROM `product` GROUP BY product_type;
