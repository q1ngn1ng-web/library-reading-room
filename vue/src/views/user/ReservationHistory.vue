<template>
  <div class="history-page">
    <h2 class="page-title">我的预约记录</h2>

    <!-- 统计卡（口径：最近 100 条） -->
    <div class="stats-row" v-loading="statsLoading">
      <div class="stat-card">
        <div class="stat-value">{{ stats.count }}</div>
        <div class="stat-label">自习次数</div>
      </div>
      <div class="stat-card">
        <div class="stat-value">{{ stats.completed }}</div>
        <div class="stat-label">完成次数</div>
      </div>
      <div class="stat-card">
        <div class="stat-value">{{ stats.hours }}<span class="stat-unit">h</span></div>
        <div class="stat-label">累计自习时长</div>
      </div>
      <div class="stat-tip">统计口径：最近 100 条记录，时长按实际签到/退座时间计算</div>
    </div>

    <!-- 状态筛选 -->
    <div class="filter-row">
      <el-radio-group v-model="statusFilter" size="mini" @change="handleFilterChange">
        <el-radio-button :label="-1">全部</el-radio-button>
        <el-radio-button :label="1">预约中</el-radio-button>
        <el-radio-button :label="5">使用中</el-radio-button>
        <el-radio-button :label="6">已完成</el-radio-button>
        <el-radio-button :label="3">已超时</el-radio-button>
        <el-radio-button :label="4">已取消</el-radio-button>
        <el-radio-button :label="7">已作废</el-radio-button>
      </el-radio-group>
    </div>

    <!-- 记录表格 -->
    <el-table :data="list" v-loading="loading" class="history-table" size="medium">
      <el-table-column label="日期" width="120">
        <template slot-scope="{ row }">{{ formatDate(row.startTime) }}</template>
      </el-table-column>
      <el-table-column label="预约时段" width="130">
        <template slot-scope="{ row }">{{ formatTime(row.startTime) }} - {{ formatTime(row.endTime) }}</template>
      </el-table-column>
      <el-table-column label="实际签到" width="150">
        <template slot-scope="{ row }">{{ formatFull(row.realStartTime) || '-' }}</template>
      </el-table-column>
      <el-table-column label="实际退座" width="150">
        <template slot-scope="{ row }">{{ formatFull(row.realEndTime) || '-' }}</template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template slot-scope="{ row }">
          <el-tag size="mini" :type="statusTagType(row.status)">{{ statusText(row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="备注">
        <template slot-scope="{ row }">{{ statusNote(row) }}</template>
      </el-table-column>
    </el-table>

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
import { getReservationHistory } from '@/api/seats'

export default {
  name: 'ReservationHistory',
  data() {
    return {
      list: [],
      total: 0,
      page: 1,
      size: 10,
      // -1 表示"全部"（后端 status 参数缺省即查全部）
      statusFilter: -1,
      loading: false,
      statsLoading: false,
      stats: { count: 0, completed: 0, hours: 0 }
    }
  },
  created() {
    this.fetchList()
    this.fetchStats()
  },
  methods: {
    // 状态文案/标签对齐后端 ReservationStatus 枚举（1成功/3超时/4取消/5已签到/6完成/7作废）
    statusText(status) {
      const map = { 1: '预约中', 2: '失败', 3: '已超时', 4: '已取消', 5: '使用中', 6: '已完成', 7: '已作废' }
      return map[Number(status)] || '未知'
    },
    statusTagType(status) {
      const map = { 1: 'primary', 2: 'info', 3: 'warning', 4: 'info', 5: 'success', 6: 'success', 7: 'info' }
      return map[Number(status)] || 'info'
    },
    statusNote(row) {
      const s = Number(row.status)
      if (s === 3) return '超时未签到，系统自动释放'
      if (s === 4) return '本人取消预约'
      if (s === 7) return '所在楼层被管理员禁用'
      if (s === 1) return '请尽快到馆签到（30 分钟内）'
      return ''
    },
    formatDate(ts) {
      return ts ? String(ts).slice(0, 10) : '-'
    },
    formatTime(ts) {
      return ts ? String(ts).slice(11, 16) : '-'
    },
    formatFull(ts) {
      return ts ? String(ts).slice(5, 16) : ''
    },
    async fetchList() {
      this.loading = true
      try {
        const params = { page: this.page, size: this.size }
        if (this.statusFilter !== -1) params.status = this.statusFilter
        const res = await getReservationHistory(params)
        // 兼容两种响应形态：裸 PageInfo（无 code 字段，/reservations/history 的实际形态）/ Result 包装
        const data = res && res.list ? res : (res && res.data)
        if (data && data.list) {
          this.list = data.list || []
          this.total = data.total || 0
        }
      } finally {
        this.loading = false
      }
    },
    handleFilterChange() {
      this.page = 1
      this.fetchList()
    },
    async fetchStats() {
      this.statsLoading = true
      try {
        const res = await getReservationHistory({ page: 1, size: 100 })
        const statsData = res && res.list ? res : (res && res.data)
        if (statsData && statsData.list) {
          const items = statsData.list || []
          let ms = 0
          items.forEach(item => {
            if (item.realStartTime && item.realEndTime) {
              const start = new Date(item.realStartTime).getTime()
              const end = new Date(item.realEndTime).getTime()
              if (end > start) ms += end - start
            }
          })
          this.stats = {
            count: items.length,
            completed: items.filter(item => Number(item.status) === 6).length,
            hours: Math.round((ms / 3600000) * 10) / 10
          }
        }
      } finally {
        this.statsLoading = false
      }
    }
  }
}
</script>

<style scoped>
.history-page {
  max-width: 1080px;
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

.stats-row {
  display: flex;
  gap: 14px;
  align-items: stretch;
  flex-wrap: wrap;
  margin-bottom: 16px;
}

.stat-card {
  flex: 0 0 150px;
  background: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  padding: 14px 18px;
}

.stat-value {
  font-size: 26px;
  font-weight: 700;
  color: var(--rr-primary);
}

.stat-unit {
  font-size: 14px;
  margin-left: 2px;
}

.stat-label {
  margin-top: 2px;
  font-size: 13px;
  color: var(--rr-text-sub);
}

.stat-tip {
  align-self: flex-end;
  font-size: 12px;
  color: var(--rr-text-sub);
}

.filter-row {
  margin-bottom: 14px;
}

.history-table {
  background: #fff;
  border-radius: var(--rr-radius);
}

.pager-row {
  margin-top: 16px;
  text-align: right;
}
</style>
