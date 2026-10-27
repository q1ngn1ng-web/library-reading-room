import request from '@/utils/request'

// 公告分页列表（用户端公告中心）
export function getNoticePage(params) {
  return request({
    url: '/notice/search',
    method: 'get',
    role: 'user',
    params
  })
}

// 最新公告（首页顶部）
export function getTopNotices() {
  return request({
    url: '/notice',
    method: 'get',
    role: 'user'
  })
}
