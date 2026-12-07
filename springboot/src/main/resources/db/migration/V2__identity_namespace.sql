-- V2 身份命名空间：聊天消息记录发送者类型；管理员与助手的消息不再关联用户账号
--
-- 背景：管理员编号与读者编号是两个独立的自增序列，会重合。聊天消息表只有一个 user_id，
-- 外键指向用户表，于是"管理员 4 号"发的消息被记成了"读者 4"；助手消息靠一个 id=0 的占位用户满足外键。
--
-- 迁移前核对（2026-12-07，线上库）：33 条消息 = 助手 2 条（user_id=0）
--   + 管理员 9 条（name 以 [管理员] 开头，user_id 是管理员编号 4、5）+ 读者 22 条；
--   没有任何预约、座位、举报引用 user_id=0。

-- 1) 发送者类型；关联用户改为可空
ALTER TABLE `chat_message`
  ADD COLUMN `sender_role` varchar(20) NOT NULL DEFAULT 'USER' COMMENT '发送者类型(USER/ADMIN/ASSISTANT)' AFTER `user_id`;
ALTER TABLE `chat_message`
  MODIFY COLUMN `user_id` int NULL COMMENT '用户ID（管理员与助手消息为空）';

-- 2) 回填：先助手（它们现在指向占位用户），再管理员
UPDATE `chat_message` SET `sender_role` = 'ASSISTANT', `user_id` = NULL WHERE `type` = 'assistant';
UPDATE `chat_message` SET `sender_role` = 'ADMIN', `user_id` = NULL
 WHERE `sender_role` = 'USER' AND `name` LIKE '[管理员]%';

-- 3) 外键在可空列上重建（仍为级联删除）
ALTER TABLE `chat_message` DROP FOREIGN KEY `fk_message_user`;
ALTER TABLE `chat_message`
  ADD CONSTRAINT `fk_message_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE ON UPDATE RESTRICT;

-- 4) 助手占位账号退役（助手消息已不再引用它）
DELETE FROM `user` WHERE `id` = 0 AND `username` = '[assistant]';

-- 5) 举报人可空：删除用户后，他提交的举报按匿名保留
ALTER TABLE `feedback` MODIFY COLUMN `reporter_id` int NULL;
