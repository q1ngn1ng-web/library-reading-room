# Spec Delta

## Purpose

约束头像等用户上传文件的入口与出口：只有登录用户可以上传，只接受能被解码的图片，体积有上限，返回的访问地址在同源部署下可以直接取回，下载接口不能被用来枚举服务器上的其它文件。

## ADDED Requirements

### Requirement: 上传必须登录

上传接口 MUST 要求有效的登录令牌；未登录的上传请求 MUST 被拒绝。

#### Scenario: 未登录上传

- **WHEN** 请求不带令牌调用上传接口
- **THEN** 返回 401，服务器上不产生新文件

#### Scenario: 已登录上传合法图片

- **WHEN** 已登录用户上传一张 JPEG 或 PNG 图片
- **THEN** 上传成功并返回该文件的访问地址

### Requirement: 只接受可解码的图片

系统 MUST 以文件内容而非文件名判断类型，只接受 JPEG、PNG、GIF；MUST 拒绝 SVG 与其它一切类型。

#### Scenario: 可执行文件改名为图片

- **WHEN** 用户上传一个把扩展名改成 `.png` 的非图片文件
- **THEN** 上传被拒绝并提示只支持图片，服务器上不产生新文件

#### Scenario: 正常图片

- **WHEN** 用户上传一张内容与扩展名一致的 PNG 图片
- **THEN** 上传成功

### Requirement: 上传体积有上限

单个上传文件 MUST NOT 超过 2MB。

#### Scenario: 超过上限

- **WHEN** 用户上传一个 3MB 的文件
- **THEN** 上传被拒绝并提示大小限制

#### Scenario: 接近上限

- **WHEN** 用户上传一个 1.9MB 的合法图片
- **THEN** 上传成功

### Requirement: 上传失败必须如实返回

存储失败时接口 MUST 返回失败，MUST NOT 返回一个指向不存在文件的地址。

#### Scenario: 存储目录不可写

- **WHEN** 上传时存储目录不可写
- **THEN** 接口返回失败及原因，不返回访问地址

### Requirement: 访问地址在同源部署下可用

上传成功后返回的地址与新用户的默认头像地址 MUST 能经线上的同源反向代理直接取回图片。

#### Scenario: 按返回地址取回

- **WHEN** 客户端把接口返回的相对地址拼在接口基地址之后发起请求
- **THEN** 得到 200 响应，内容类型为图片

#### Scenario: 新注册用户的默认头像

- **WHEN** 新用户注册完成并进入个人资料页
- **THEN** 默认头像能正常显示，不出现裂图

### Requirement: 文件下载不得枚举

下载接口 MUST 只按完整文件名返回文件，MUST NOT 做模糊匹配，MUST NOT 列举目录内容。

#### Scenario: 以文件名片段请求

- **WHEN** 请求路径中的文件名只是某个真实文件名的一部分
- **THEN** 返回 404

#### Scenario: 请求不存在的文件

- **WHEN** 请求一个格式合法但不存在的文件名
- **THEN** 返回 404，响应体不包含任何其它文件名

### Requirement: 下载响应禁止类型嗅探

下载图片时响应 MUST 携带与内容一致的 `Content-Type` 和 `X-Content-Type-Options: nosniff`。

#### Scenario: 下载一张 PNG

- **WHEN** 请求一张 PNG 头像
- **THEN** 响应头包含 `Content-Type: image/png` 与 `X-Content-Type-Options: nosniff`
