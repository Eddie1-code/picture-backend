-- =====================================================================
-- 云图库 · 会员兑换码下线：删除 user.vipCode 列（幂等版）
-- 数据库：picture    字符集：utf8mb4   引擎：InnoDB
-- 说明：
--   - 会员开通改为支付宝支付，兑换码整体废弃，不保留历史数据
--   - 先通过 information_schema 判断列是否存在再 DROP，重复执行安全
--   - 执行前需先选中目标库（USE picture;），否则 DATABASE() 为空、脚本不做任何事
-- 线上执行顺序（不能反）：
--   1. feature_vip_order.sql（只新增表，不影响旧代码）
--   2. 部署新代码（新代码已不再读写 vipCode）
--   3. 本脚本（若先删列，仍在运行的旧代码查询 user 表会因找不到列而报错）
-- =====================================================================
SET NAMES utf8mb4;

SET @dbn := DATABASE();
SET @col := 'vipCode';
SET @exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = @dbn AND TABLE_NAME = 'user' AND COLUMN_NAME = @col);
SET @sql := IF(@exists > 0,
               'ALTER TABLE `user` DROP COLUMN `vipCode`',
               'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- =====================================================================
-- 完成
-- =====================================================================
