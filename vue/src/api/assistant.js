import request from '@/utils/request'

// AI 助手问答（联动准入：需当前有效预约）
export function askAssistant(question) {
  return request({
    url: '/assistant/ask',
    method: 'post',
    role: 'user',
    data: { question }
  })
}
