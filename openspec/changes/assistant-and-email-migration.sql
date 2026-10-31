-- 迁移：llm-assistant（seat.features + 助手账号）与 email-notify（user.email）
-- 幂等：可重复执行；MySQL 8.0
USE library_room;

-- 1. 座位属性列（llm-assistant）
SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='library_room' AND TABLE_NAME='seat' AND COLUMN_NAME='features');
SET @ddl := IF(@col_exists=0,
  'ALTER TABLE seat ADD COLUMN features VARCHAR(100) NULL COMMENT ''座位属性(逗号分隔:WINDOW/AISLE/POWER)''',
  'SELECT 1');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 预标规则（可在管理端修正）：number 尾号 0/9 = 靠窗；尾号 3/8 = 电源位
UPDATE seat SET features = 'WINDOW'
  WHERE (features IS NULL OR features = '') AND (number % 10 IN (0, 9));
UPDATE seat SET features = CONCAT(features, ',POWER')
  WHERE number % 5 = 3 AND (features IS NULL OR features NOT LIKE '%POWER%');
UPDATE seat SET features = 'POWER'
  WHERE number % 5 = 3 AND (features IS NULL OR features = '');

-- 2. 助手账号（id=0，供 chat_message.user_id 外键；NO_AUTO_VALUE_ON_ZERO 允许显式 0）
SET SESSION sql_mode = CONCAT(@@sql_mode, ',NO_AUTO_VALUE_ON_ZERO');
INSERT IGNORE INTO user (id, username, password, nickname, role, avatar)
VALUES (0, '[assistant]', '$2a$10$DisabledNoLoginPlaceholder000000000000000000000000000000', '[助手]', 'student', 'assistant.png');

-- 3. 用户邮箱列（email-notify）
SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='library_room' AND TABLE_NAME='user' AND COLUMN_NAME='email');
SET @ddl := IF(@col_exists=0,
  'ALTER TABLE user ADD COLUMN email VARCHAR(120) NULL COMMENT ''绑定邮箱''',
  'SELECT 1');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
