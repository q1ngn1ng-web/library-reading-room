import request from '@/utils/request'

/**
 * 上传文件。走 axios 实例，所以接口前缀、token 头、401 自动登出、统一的错误处理全都自动生效。
 *
 * 为什么不用 el-upload 的 action：action 是浏览器直接发起的请求，不经过 axios 实例，
 * 基地址和 token 头都得另外配，漏配一处就是 404 / 401（管理端头像上传就是这样坏的）。
 * 页面里用 el-upload 的 http-request 调这个函数。
 *
 * @param {string} url 后端路径，例如 /files/upload、/admin/avatar
 * @param {File} file 要上传的文件
 * @param {'user'|'admin'} role 用哪个身份的令牌
 * @returns {Promise<Object>} 后端的 Result 对象；成功时 data 是文件的访问地址
 */
export function uploadFile(url, file, role) {
  const form = new FormData()
  form.append('file', file)
  return request({
    url,
    method: 'post',
    role,
    data: form
  })
}

/** 上传前的类型与大小限制：只收 JPG / PNG / GIF，最大 2MB（与后端一致）。不通过时提示并返回 false，请求不会发出。 */
export function validateImageFile(file, message) {
  const allowed = ['image/jpeg', 'image/png', 'image/gif']
  if (!allowed.includes(file.type)) {
    message.error('只能上传 JPG、PNG 或 GIF 格式的图片')
    return false
  }
  if (file.size > 2 * 1024 * 1024) {
    message.error('图片大小不能超过 2MB')
    return false
  }
  return true
}
