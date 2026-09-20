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
