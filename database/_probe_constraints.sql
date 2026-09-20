-- ============================================================================
-- P1 约束自检探针（只读验证，事务回滚，不落任何数据）
-- 用法：mysql --force ... < database/_probe_constraints.sql
-- 期望：标注 [SHOULD-FAIL] 的语句报 ERROR；标注 [SHOULD-PASS] 的语句无输出
-- ============================================================================
USE `campus_market`;
SET NAMES utf8mb4;
SET autocommit = 0;
START TRANSACTION;

SELECT '### 准备探针数据' AS step;
INSERT INTO `user` (`id`,`username`,`password`,`nickname`) VALUES
  (900001,'probe_seller','x','探针卖家'),
  (900002,'probe_buyer','x','探针买家');
INSERT INTO `product` (`id`,`user_id`,`category_id`,`title`,`price`,`condition_level`,`trade_method`,`status`)
  VALUES (900001,900001,1,'探针商品',10.00,'LIKE_NEW','FACE_TO_FACE','ON_SALE');
INSERT INTO `trade` (`id`,`trade_no`,`product_id`,`buyer_id`,`seller_id`,`price`,`status`)
  VALUES (900001,'PROBE-NO-1',900001,900002,900001,10.00,'COMPLETED');
INSERT INTO `user_credit` (`id`,`user_id`) VALUES (900001,900001);
INSERT INTO `favorite` (`id`,`user_id`,`product_id`) VALUES (900001,900002,900001);
INSERT INTO `conversation` (`id`,`product_id`,`buyer_id`,`seller_id`) VALUES (900001,900001,900002,900001);
INSERT INTO `review` (`id`,`trade_id`,`product_id`,`reviewer_id`,`reviewee_id`,`rating`)
  VALUES (900001,900001,900001,900002,900001,5);
SELECT '### 以上为 SHOULD-PASS（无 ERROR 即通过）' AS step;

SELECT '### UK-01 user.username 唯一' AS step;
INSERT INTO `user` (`id`,`username`,`password`,`nickname`) VALUES (900003,'probe_seller','x','重名'); -- [SHOULD-FAIL 1062]

SELECT '### UK-02 favorite(user_id,product_id) 防重复收藏' AS step;
INSERT INTO `favorite` (`id`,`user_id`,`product_id`) VALUES (900002,900002,900001); -- [SHOULD-FAIL 1062]

SELECT '### UK-03 conversation(product_id,buyer_id) 唯一会话' AS step;
INSERT INTO `conversation` (`id`,`product_id`,`buyer_id`,`seller_id`) VALUES (900002,900001,900002,900001); -- [SHOULD-FAIL 1062]

SELECT '### UK-04 trade.trade_no 唯一' AS step;
INSERT INTO `trade` (`id`,`trade_no`,`product_id`,`buyer_id`,`seller_id`,`price`) VALUES (900002,'PROBE-NO-1',900001,900002,900001,10.00); -- [SHOULD-FAIL 1062]

SELECT '### UK-05 review(trade_id,reviewer_id) 防重复评价' AS step;
INSERT INTO `review` (`id`,`trade_id`,`product_id`,`reviewer_id`,`reviewee_id`,`rating`) VALUES (900002,900001,900001,900002,900001,4); -- [SHOULD-FAIL 1062]

SELECT '### UK-06 user_credit.user_id 唯一' AS step;
INSERT INTO `user_credit` (`id`,`user_id`) VALUES (900002,900001); -- [SHOULD-FAIL 1062]

SELECT '### UK-07 category.code 唯一' AS step;
INSERT INTO `category` (`id`,`name`,`code`,`parent_id`) VALUES (900001,'重码','books',0); -- [SHOULD-FAIL 1062]

SELECT '### CK-01 review.rating BETWEEN 1 AND 5' AS step;
INSERT INTO `review` (`id`,`trade_id`,`product_id`,`reviewer_id`,`reviewee_id`,`rating`) VALUES (900003,900001,900001,900001,900002,6); -- [SHOULD-FAIL 3819]

SELECT '### CK-02 user_credit.credit_score BETWEEN 0 AND 100' AS step;
INSERT INTO `user_credit` (`id`,`user_id`,`credit_score`) VALUES (900003,900002,150); -- [SHOULD-FAIL 3819]

SELECT '### CK-03 product.price >= 0' AS step;
INSERT INTO `product` (`id`,`user_id`,`category_id`,`title`,`price`,`condition_level`,`trade_method`) VALUES (900002,900001,1,'负价',-1.00,'LIKE_NEW','FACE_TO_FACE'); -- [SHOULD-FAIL 3819]

SELECT '### CK-04 agent_audit_log.risk_score BETWEEN 0 AND 100' AS step;
INSERT INTO `agent_audit_log` (`id`,`product_id`,`user_id`,`product_title`,`result`,`risk_score`) VALUES (900001,900001,900001,'探针','PASS',101); -- [SHOULD-FAIL 3819]

SELECT '### FK-01 product.user_id 外键' AS step;
INSERT INTO `product` (`id`,`user_id`,`category_id`,`title`,`price`,`condition_level`,`trade_method`) VALUES (900003,999999,1,'无主商品',1.00,'LIKE_NEW','FACE_TO_FACE'); -- [SHOULD-FAIL 1452]

SELECT '### FK-02 trade.product_id 外键' AS step;
INSERT INTO `trade` (`id`,`trade_no`,`product_id`,`buyer_id`,`seller_id`,`price`) VALUES (900003,'PROBE-NO-2',888888,900002,900001,1.00); -- [SHOULD-FAIL 1452]

SELECT '### 回滚，数据库保持干净' AS step;
ROLLBACK;

SELECT '### 探针后行数（应全部为 0）' AS step;
SELECT
  (SELECT COUNT(*) FROM `user`         WHERE id >= 900000) AS probe_user,
  (SELECT COUNT(*) FROM `product`      WHERE id >= 900000) AS probe_product,
  (SELECT COUNT(*) FROM `trade`        WHERE id >= 900000) AS probe_trade,
  (SELECT COUNT(*) FROM `review`       WHERE id >= 900000) AS probe_review,
  (SELECT COUNT(*) FROM `favorite`     WHERE id >= 900000) AS probe_favorite,
  (SELECT COUNT(*) FROM `conversation` WHERE id >= 900000) AS probe_conv,
  (SELECT COUNT(*) FROM `user_credit`  WHERE id >= 900000) AS probe_credit;
