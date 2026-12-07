/**
 * 纯函数：把后端返回的头像字段解析成浏览器能直接取到图片的地址。
 * 单独放一个文件是为了能在 Node 里直接验证规则（见 tasks.md 任务 1.2）。
 *
 * 规则（与 openspec/changes/frontend-hardening/design.md 的 D1 一致）：
 * - 以 /files/ 开头：接口基地址 + 该路径。线上只有 /api 前缀会转到后端，
 *   而基地址只有前端知道，所以由前端拼。
 * - 以 http:// 或 https:// 开头：后端过去自己拼主机和端口留下的历史数据，
 *   线上打不开；只取最后一段文件名，按裸文件名处理。
 * - 裸文件名或空值：打包的默认头像。历史演示数据里的 avatar1.png 这类是 1×1 的占位图，
 *   而且换一台服务器就不存在，直接显示默认头像比裂图好。
 *
 * @param {string} src 后端返回的头像字段
 * @param {string} baseApi 接口基地址（线上是 /api，本地是 http://localhost:9090）
 * @param {string} fallback 解析不出时使用的默认头像
 * @returns {string}
 */
export function resolveAvatarUrl(src, baseApi, fallback) {
  if (typeof src !== 'string') {
    return fallback
  }
  const value = src.trim()
  if (value === '') {
    return fallback
  }
  if (/^https?:\/\//i.test(value)) {
    const name = value.split(/[?#]/)[0].split('/').pop()
    return resolveAvatarUrl(name, baseApi, fallback)
  }
  if (value.indexOf('/files/') === 0) {
    return baseApi + value
  }
  return fallback
}
