-- =====================================================================
-- 云图库 · 会员订单表
-- 数据库：picture    字符集：utf8mb4   引擎：InnoDB
-- 说明：
--   - outTradeNo 为商户订单号（VIP + 雪花 ID），唯一
--   - totalFen 存分，避免浮点误差；展示时用 MoneyUtils 转元
--   - expireTime 是支付截止时间，同时作为 time_expire 传给支付宝
--   - createTime / updateTime 只作记录，不参与时间比较
-- 本脚本可幂等执行（MySQL 5.7 / 8.x 均兼容，索引通过 information_schema 判断）
-- =====================================================================
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

CREATE TABLE IF NOT EXISTS vip_order (
    id                BIGINT       NOT NULL COMMENT '主键' PRIMARY KEY,
    outTradeNo        VARCHAR(64)  NOT NULL COMMENT '商户订单号：VIP + 雪花 ID',
    userId            BIGINT       NOT NULL COMMENT '下单用户',
    planId            VARCHAR(32)  NOT NULL COMMENT '套餐 ID（下单快照）',
    planName          VARCHAR(64)  NOT NULL COMMENT '套餐名（下单快照，同时用作 subject）',
    durationDays      INT          NOT NULL COMMENT '套餐天数（快照）',
    totalFen          BIGINT       NOT NULL COMMENT '金额，单位分（快照）',
    payScene          TINYINT      NOT NULL COMMENT '1-电脑网站 2-手机网站',
    status            TINYINT      NOT NULL DEFAULT 0 COMMENT '0-待支付 1-已支付 2-已关闭',
    expireTime        DATETIME     NOT NULL COMMENT '支付截止时间 = 下单时间 + 15 分钟',
    alipayTradeNo     VARCHAR(64)      NULL COMMENT '支付宝交易号',
    alipayTradeStatus VARCHAR(32)      NULL COMMENT '支付宝交易状态',
    payTime           DATETIME         NULL COMMENT '付款时间',
    grantSource       TINYINT          NULL COMMENT '1-异步通知 2-主动查单 3-定时补偿',
    vipExpireBefore   DATETIME         NULL COMMENT '开通前到期时间',
    vipExpireAfter    DATETIME         NULL COMMENT '开通后到期时间',
    createTime        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updateTime        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    isDelete          TINYINT      NOT NULL DEFAULT 0 COMMENT '是否删除'
) COMMENT = '会员订单' COLLATE = utf8mb4_unicode_ci;

SET @dbn := DATABASE();

-- 商户订单号唯一
SET @idx := 'uk_outTradeNo';
SET @exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = @dbn AND TABLE_NAME = 'vip_order' AND INDEX_NAME = @idx);
SET @sql := IF(@exists = 0,
               'CREATE UNIQUE INDEX uk_outTradeNo ON vip_order (outTradeNo)',
               'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 支付宝交易号唯一（允许多行为 NULL）
SET @idx := 'uk_alipayTradeNo';
SET @exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = @dbn AND TABLE_NAME = 'vip_order' AND INDEX_NAME = @idx);
SET @sql := IF(@exists = 0,
               'CREATE UNIQUE INDEX uk_alipayTradeNo ON vip_order (alipayTradeNo)',
               'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 用户订单列表 / 下单前处理旧单
SET @idx := 'idx_userId_status';
SET @exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = @dbn AND TABLE_NAME = 'vip_order' AND INDEX_NAME = @idx);
SET @sql := IF(@exists = 0,
               'CREATE INDEX idx_userId_status ON vip_order (userId, status)',
               'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 补偿任务按状态 + 截止时间扫描
SET @idx := 'idx_status_expireTime';
SET @exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = @dbn AND TABLE_NAME = 'vip_order' AND INDEX_NAME = @idx);
SET @sql := IF(@exists = 0,
               'CREATE INDEX idx_status_expireTime ON vip_order (status, expireTime)',
               'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET FOREIGN_KEY_CHECKS = 1;
-- =====================================================================
-- 完成
-- =====================================================================
