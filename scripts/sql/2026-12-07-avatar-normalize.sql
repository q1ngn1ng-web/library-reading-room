-- 头像地址归一化（security-hygiene 任务 3.3）
--
-- 背景：后端现在只返回 /files/{文件名} 这种相对地址。库里存量有三种写法：
--   1) 光文件名          例：default.png
--   2) 带主机端口的绝对地址 例：http://<host>:80/files/qy-default.png
--   3) /files/{文件名}   （本次之后的新数据）
-- 前端把头像字段直接当图片地址用，所以要统一成 3)，并把"指向的文件不存在或不是图片"的记录
-- 改成默认头像（例：聊天消息里有一个头像值是 .exe 文件名）。
--
-- 执行方式：sudo mysql library_room < 本文件
-- 执行前已做全库备份；执行前后各记录一次计数（见 tasks.md 的验收记录）。

-- 1) 统一成相对地址：取最后一个斜杠之后的部分作为文件名
UPDATE `user` SET avatar = CONCAT('/files/', SUBSTRING_INDEX(avatar, '/', -1))
 WHERE avatar IS NOT NULL AND avatar <> '' AND avatar NOT LIKE '/files/%';

UPDATE `admin` SET avatar = CONCAT('/files/', SUBSTRING_INDEX(avatar, '/', -1))
 WHERE avatar IS NOT NULL AND avatar <> '' AND avatar NOT LIKE '/files/%';

UPDATE `chat_message` SET avatar = CONCAT('/files/', SUBSTRING_INDEX(avatar, '/', -1))
 WHERE avatar IS NOT NULL AND avatar <> '' AND avatar NOT LIKE '/files/%';

-- 2) 指向的文件不存在或不是图片的，改成默认头像
--    名单 = 存储目录（springboot/file/）里实际存在的图片文件名，执行前已核对
UPDATE `user` SET avatar = '/files/default-avatar.png'
 WHERE avatar NOT IN ('/files/admin.png', '/files/admin1.png', '/files/admin2.png',
                      '/files/avatar1.png', '/files/avatar2.png', '/files/avatar3.png',
                      '/files/default.png', '/files/default-avatar.png', '/files/qy-default.png');

UPDATE `admin` SET avatar = '/files/default-avatar.png'
 WHERE avatar NOT IN ('/files/admin.png', '/files/admin1.png', '/files/admin2.png',
                      '/files/avatar1.png', '/files/avatar2.png', '/files/avatar3.png',
                      '/files/default.png', '/files/default-avatar.png', '/files/qy-default.png');

UPDATE `chat_message` SET avatar = '/files/default-avatar.png'
 WHERE avatar NOT IN ('/files/admin.png', '/files/admin1.png', '/files/admin2.png',
                      '/files/avatar1.png', '/files/avatar2.png', '/files/avatar3.png',
                      '/files/default.png', '/files/default-avatar.png', '/files/qy-default.png');
