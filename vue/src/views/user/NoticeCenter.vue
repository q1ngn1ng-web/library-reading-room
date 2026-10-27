<template>
  <div class="notice-page">
    <h2 class="page-title">公告中心</h2>

    <div v-loading="loading" class="notice-list">
      <div v-if="!loading && list.length === 0" class="notice-empty">
        暂无公告
      </div>
      <div v-for="item in list" :key="item.id" class="notice-card">
        <div class="notice-head">
          <span class="notice-name">{{ item.name }}</span>
          <span class="notice-time">{{ item.time }}</span>
        </div>
        <div class="notice-content">{{ item.content }}</div>
      </div>
    </div>

    <div class="pager-row">
      <el-pagination
        background
        layout="prev, pager, next, total"
        :total="total"
        :page-size="size"
        :current-page.sync="page"
        @current-change="fetchList"
      ></el-pagination>
    </div>
  </div>
</template>

<script>
import { getNoticePage } from '@/api/notice'

export default {
  name: 'NoticeCenter',
  data() {
    return {
      list: [],
      total: 0,
      page: 1,
      size: 10,
      loading: false
    }
  },
  created() {
    this.fetchList()
  },
  methods: {
    async fetchList() {
      this.loading = true
      try {
        const res = await getNoticePage({ pageNum: this.page, pageSize: this.size })
        if (res.code === '0' && res.data) {
          this.list = res.data.list || []
          this.total = res.data.total || 0
        }
      } finally {
        this.loading = false
      }
    }
  }
}
</script>

<style scoped>
.notice-page {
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

.notice-list {
  min-height: 200px;
}

.notice-card {
  background: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  padding: 16px 20px;
  margin-bottom: 14px;
}

.notice-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.notice-name {
  font-weight: 700;
  font-size: 15px;
  color: var(--rr-text);
}

.notice-time {
  font-size: 12px;
  color: var(--rr-text-sub);
}

.notice-content {
  margin-top: 8px;
  font-size: 14px;
  line-height: 1.7;
  color: #606266;
  white-space: pre-wrap;
  word-break: break-word;
}

.notice-empty {
  background: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  padding: 40px 0;
  text-align: center;
  color: var(--rr-text-sub);
}

.pager-row {
  margin-top: 16px;
  text-align: right;
}
</style>
