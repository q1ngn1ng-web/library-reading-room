<template>
  <div class="feedback-page">
    <h2 class="page-title">我的举报</h2>

    <div v-loading="loading" class="feedback-list">
      <div v-if="!loading && list.length === 0" class="feedback-empty">
        暂无举报记录。在聊天室内可对消息发起举报（喧哗 / 违规饮食 / 占座等）。
      </div>
      <div v-for="item in list" :key="item.id" class="feedback-card">
        <div class="feedback-head">
          <span class="feedback-type">
            <el-tag size="mini" effect="plain">{{ typeText(item.type) }}</el-tag>
          </span>
          <span class="feedback-time">提交于 {{ formatFull(item.createdAt) }}</span>
          <el-tag size="mini" :type="statusTagType(item.status)">{{ statusText(item.status) }}</el-tag>
        </div>
        <div class="feedback-content" v-if="item.content">{{ item.content }}</div>
        <div class="feedback-handle" v-if="Number(item.status) !== 0">
          <template v-if="item.handleNote">处理备注：{{ item.handleNote }}</template>
          <template v-if="item.handledAt">（{{ formatFull(item.handledAt) }}）</template>
        </div>
      </div>
    </div>
  </div>
</template>

<script>
import { myFeedback } from '@/api/feedback'

export default {
  name: 'MyFeedback',
  data() {
    return {
      list: [],
      loading: false
    }
  },
  created() {
    this.fetchList()
  },
  methods: {
    // 类型对齐后端 VALID_TYPES
    typeText(type) {
      const map = { TALK: '喧哗', EAT: '违规饮食', SEAT_OCCUPY: '占座', OTHER: '其他' }
      return map[type] || '其他'
    },
    // 状态对齐后端：0 待处理 / 1 已处理 / 2 驳回
    statusText(status) {
      const map = { 0: '待处理', 1: '已处理', 2: '已驳回' }
      return map[Number(status)] || '待处理'
    },
    statusTagType(status) {
      const map = { 0: 'warning', 1: 'success', 2: 'info' }
      return map[Number(status)] || 'warning'
    },
    formatFull(ts) {
      return ts ? String(ts).slice(0, 16) : '-'
    },
    async fetchList() {
      this.loading = true
      try {
        const res = await myFeedback()
        if (res.code === '0') {
          this.list = res.data || []
        }
      } finally {
        this.loading = false
      }
    }
  }
}
</script>

<style scoped>
.feedback-page {
  max-width: 860px;
  margin: 0 auto;
}

.page-title {
  margin: 0 0 16px;
  font-size: 20px;
  color: var(--rr-text);
  padding-left: 12px;
  border-left: 4px solid var(--rr-primary);
  line-height: 1.3;
}

.feedback-list {
  min-height: 200px;
}

.feedback-card {
  background: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  padding: 14px 20px;
  margin-bottom: 12px;
}

.feedback-head {
  display: flex;
  align-items: center;
  gap: 10px;
}

.feedback-time {
  flex: 1;
  font-size: 12px;
  color: var(--rr-text-sub);
}

.feedback-content {
  margin-top: 8px;
  font-size: 14px;
  color: #606266;
  line-height: 1.6;
  word-break: break-word;
}

.feedback-handle {
  margin-top: 8px;
  font-size: 13px;
  color: var(--rr-primary);
  background: var(--rr-primary-bg);
  border-radius: 8px;
  padding: 8px 12px;
}

.feedback-empty {
  background: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  padding: 40px 0;
  text-align: center;
  color: var(--rr-text-sub);
}
</style>
