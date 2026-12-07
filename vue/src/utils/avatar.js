import defaultAvatar from '@/assets/default-avatar.png'
import { resolveAvatarUrl } from './avatarUrl'

const BASE_API = process.env.VUE_APP_BASE_API || ''

/**
 * 头像地址解析：所有展示头像的地方都用它，不要直接把后端返回的字段当图片地址用。
 * @param {string} src 后端返回的头像字段
 * @returns {string} 浏览器可直接取到图片的地址
 */
export function resolveAvatar(src) {
  return resolveAvatarUrl(src, BASE_API, defaultAvatar)
}
