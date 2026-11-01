<template>
  <div class="home-page">
    <!-- 问候条 -->
    <div class="greet-bar">
      <div class="greet-text">{{ greeting }}，{{ user.name || user.nickname || '读者' }}</div>
      <div class="greet-sub">{{ todayText }} · 今天想去图书馆吗？</div>
    </div>

    <div class="workbench">
      <!-- 左：当前预约状态（首屏唯一答案） -->
      <div class="wb-left">
        <div class="panel-title">当前预约</div>
        <el-card class="status-card" v-loading="loading">
          <div v-if="!activeReservation || !formatReservation(activeReservation).seatNumber" class="empty-state">
            <i class="el-icon-notebook-2 empty-icon"></i>
            <div class="empty-text">当前没有进行中的预约</div>
            <el-button type="primary" round @click="$router.push('/seat-reservation')">立即去预约</el-button>
          </div>
          <div v-else class="state-body">
            <div class="seat-big">{{ formatReservation(activeReservation).floorNumber }} 楼
              <span class="seat-num">{{ formatReservation(activeReservation).seatNumber }} 号</span>
            </div>
            <div class="state-line">
              <el-tag size="small" :type="getStatusTagType(formatReservation(activeReservation).status)">
                {{ getReservationStatusText(formatReservation(activeReservation).status) }}
              </el-tag>
              <span class="state-time">{{ reservationTimeInfo }}</span>
            </div>
            <div class="state-actions">
              <el-button v-if="isReservedStatus(formatReservation(activeReservation).status)" type="primary" size="small" @click="handleCheckIn()">签到</el-button>
              <el-button v-if="isCheckedInStatus(formatReservation(activeReservation).status)" type="warning" size="small" @click="handleCheckOut()">退座</el-button>
              <el-button v-if="isReservedStatus(formatReservation(activeReservation).status)" size="small" @click="handleCancelReservation()">取消</el-button>
            </div>
          </div>
        </el-card>
      </div>

      <!-- 右：快捷入口 + AI 推荐 + 公告 -->
      <div class="wb-right">
        <div class="panel-title">快捷入口</div>
        <div class="quick-grid">
          <div class="quick-card" @click="$router.push('/seat-reservation')">
            <i class="el-icon-place q-icon"></i><div>立即预约</div>
          </div>
          <div class="quick-card" @click="$router.push('/assistant')">
            <i class="el-icon-magic-stick q-icon"></i><div>AI 推荐</div>
          </div>
          <div class="quick-card" @click="$router.push('/history')">
            <i class="el-icon-document q-icon"></i><div>预约记录</div>
          </div>
          <div class="quick-card" @click="$router.push('/notices')">
            <i class="el-icon-bell q-icon"></i><div>公告中心</div>
          </div>
        </div>

        <div class="panel-title">AI 推荐</div>
        <el-card class="ai-card">
          <div v-if="!aiAsked" class="ai-idle">
            让 AI 根据实时座位与你的习惯，推荐一个合适的座位。
            <el-button type="primary" size="mini" round :loading="aiLoading" @click="askAiRecommend" style="margin-left: 10px;">试试</el-button>
          </div>
          <div v-else class="ai-answer">
            <i class="el-icon-magic-stick"></i> {{ aiReply || '思考中…' }}
            <div v-if="aiGo" style="margin-top: 8px;">
              <el-button type="primary" size="mini" @click="$router.push({ path: '/seat-reservation', query: { floor: aiGo.floor, seat: aiGo.seat } })">去预约 {{ aiGo.floor }} 楼 {{ aiGo.seat }} 号</el-button>
            </div>
          </div>
        </el-card>

        <div class="panel-title with-more">最新公告
          <el-button type="text" size="mini" @click="$router.push('/notices')">更多 »</el-button>
        </div>
        <el-card class="notice-card">
          <div v-if="data.length === 0" class="notice-empty">暂无公告</div>
          <div v-for="item in data.slice(0, 2)" :key="item.id" class="notice-line">
            <span class="notice-name">《{{ item.name }}》</span>
            <span class="notice-content">{{ item.content }}</span>
          </div>
        </el-card>
      </div>
    </div>
  </div>
</template>
            <div style="padding: 0 20px">{{item.content}}</div>
          </el-collapse-item>
        </el-collapse>
      </div>
      <div style="flex: 1; margin-left: 20px;">
        <el-card class="reservation-card">
          <div slot="header">
            <span>🕒 我的当前预约</span>
            <el-button
              size="mini"
              @click="$router.push('/seat-reservation')"
              style="float: right; padding: 3px 0"
            >
              {{ activeReservation ? '修改预约' : '去预约' }}
            </el-button>
          </div>

          <div v-loading="loading">
            <!-- 无预约时显示提示 -->
            <div v-if="!activeReservation || !formatReservation(activeReservation)" class="empty-tip">
              <i class="el-icon-info"></i> 当前没有进行中的预约
            </div>

            <!-- 有预约时显示竖式卡片 -->
            <div v-else class="reservation-vertical-card">
              <div v-if="activeReservation" class="reservation-info">
                <div class="reservation-item">
                  <div class="item-label">楼层/座位</div>
                  <div class="item-value">{{ formatReservation(activeReservation).floorNumber }}楼{{ formatReservation(activeReservation).seatNumber }}号</div>
                </div>

                <div class="reservation-item">
                  <div class="item-label">日期</div>
                  <div class="item-value">{{ formatReservation(activeReservation).dateOnly }}</div>
                </div>

                <div class="reservation-item">
                  <div class="item-label">时间段</div>
                  <div class="item-value">{{ formatReservation(activeReservation).timeRange }}</div>
                </div>

                <div class="reservation-item">
                  <div class="item-label">预约超时时间</div>
                  <div class="item-value">{{ formatTimeoutAt(activeReservation) }}</div>
                </div>

                <div class="reservation-item">
                  <div class="item-label">状态</div>
                  <div class="item-value">
                    <el-tag :type="getStatusTagType(formatReservation(activeReservation).status)" size="small">
                      {{ getReservationStatusText(formatReservation(activeReservation).status) }}
                    </el-tag>
                  </div>
                </div>

                <div class="reservation-item">
                  <div class="item-label">操作</div>
                  <div class="item-value">
                    <!-- 已预约状态显示签到和取消按钮 -->
                    <template v-if="isReservedStatus(formatReservation(activeReservation).status)">
                      <el-button
                        size="mini"
                        type="primary"
                        @click="handleCheckIn()"
                      >
                        签到
                      </el-button>
                      <el-button
                        size="mini"
                        type="danger"
                        @click="handleCancelReservation()"
                      >
                        取消预约
                      </el-button>
                    </template>

                    <!-- 已签到状态显示退座按钮 -->
                    <template v-if="isCheckedInStatus(formatReservation(activeReservation).status)">
                      <el-button
                        size="mini"
                        type="warning"
                        @click="handleCheckOut()"
                      >
                        退座
                      </el-button>
                    </template>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </el-card>
      </div>
    </div>
  </div>
</template>

<script>
import request from "@/utils/request";
import { askAssistant } from '@/api/assistant';
import { mapState, mapActions } from 'vuex';
import { formatDateTime } from '@/utils/dateUtils';
import { RESERVATION_STATUS, getReservationStatusText, getReservationStatusTagType } from '@/utils/reservationUtils';

export default {
  name: 'HomeView',

  data() {
    return {
      activeName: '1',
      data: [],
      user: localStorage.getItem("user") ? JSON.parse(localStorage.getItem("user")) : {},
      admin: localStorage.getItem("admin") ? JSON.parse(localStorage.getItem("admin")) : {},
      baseURL: process.env.VUE_APP_BASE_API,
      loading: false,
      refreshTimer: null,
      aiReply: '',
      aiLoading: false,
      aiAsked: false,
      aiGo: null
    };
  },
  computed: {
    ...mapState('seat', ['activeReservation']),
    greeting() {
      const h = new Date().getHours();
      if (h < 6) return '夜深了';
      if (h < 12) return '早上好';
      if (h < 14) return '中午好';
      if (h < 18) return '下午好';
      return '晚上好';
    },
    todayText() {
      const d = new Date();
      const date = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
      const week = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][d.getDay()];
      return `${date} ${week}`;
    }
  },
  mounted() {
    this.findNotice();
    this.fetchCurrentReservation();

    // 设置定时刷新 - 每30秒刷新一次预约状态
    this.refreshTimer = setInterval(() => {
      this.refreshData();
    }, 30000);
  },
  beforeDestroy() {
    // 组件销毁前清除定时器
    if (this.refreshTimer) {
      clearInterval(this.refreshTimer);
    }
  },
  methods: {
    ...mapActions('seat', [
      'fetchCurrentReservation',
      'cancelReservation',
      'checkIn',
      'checkOut'
    ]),
    // 首页 AI 一句话推荐（点击才调用，控制配额消耗）
    async askAiRecommend() {
      this.aiLoading = true;
      this.aiAsked = true;
      try {
        const res = await askAssistant('1楼推荐一个旁边和对面都没有人的座位');
        if (res.code === '0') {
          this.aiReply = res.data;
          const m = (res.data || '').match(/(?:推荐|已为你预约)\s*(\d+)\s*楼\s*(\d+)\s*号/);
          this.aiGo = m ? { floor: Number(m[1]), seat: Number(m[2]) } : null;
        } else {
          this.aiReply = res.msg || '助手暂时无法推荐';
        }
      } finally {
        this.aiLoading = false;
      }
    },
    findNotice() {
      request.get("/notice").then(res => {
        if (res.code === '0') {
          this.data = res.data;
          this.activeName = res.data[0]?.id;
        } else {
          this.$message.error(res.msg)
        }
      })
    },
    // 格式化预约信息用于表格显示
    formatReservation(reservation) {
      // 检查是否为有效的预约对象
      if (!reservation || typeof reservation !== 'object' || Array.isArray(reservation)) {

        return {
          status: 0, // 设置为可预约状态
          _originalStatus: null
        };
      }

      // 检查是否存在嵌套结构（reservation和seat对象）
      let reservationData = reservation;
      let seatData = {};

      if (reservation.reservation && typeof reservation.reservation === 'object') {
        reservationData = reservation.reservation;
        seatData = reservation.seat || {};

        // 构建扁平化的结构
        const flatReservation = {
          // 预约信息
          id: reservationData.id,
          reservationId: reservationData.id,
          userId: reservationData.userId,
          seatId: reservationData.seatId,
          status: reservationData.status,
          startTime: reservationData.startTime,
          endTime: reservationData.endTime,
          realStartTime: reservationData.realStartTime,
          realEndTime: reservationData.realEndTime,
          timeout_at: reservationData.timeoutAt,

          // 座位信息
          floorNumber: seatData.roomId,
          seatNumber: seatData.number,

          // 保留原始数据
          _originalData: reservation
        };

        return this.formatFlatReservation(flatReservation);
      }

      // 如果已经是扁平结构，直接处理
      return this.formatFlatReservation(reservation);
    },
    // 处理扁平化的预约数据结构
    formatFlatReservation(reservation) {
      // 检查是否包含必要字段
      if (!reservation.reservationId && !reservation.id) {
        return {
          status: 0, // 设置为可预约状态
          _originalStatus: reservation.status
        };
      }

      // 确保处理所有可能的字段名称
      const reservationId = reservation.reservationId || reservation.id;
      const floorNumber = reservation.floorNumber || reservation.floor_number || reservation.roomId || reservation.room_id;
      const seatNumber = reservation.seatNumber || reservation.seat_number || reservation.number;
      const startTimeStr = reservation.startTime || reservation.start_time;
      const endTimeStr = reservation.endTime || reservation.end_time;
      const realStartTimeStr = reservation.realStartTime || reservation.real_start_time;
      const timeoutAtStr = reservation.timeoutAt || reservation.timeout_at;

      // 必要字段检查
      if (!floorNumber || !seatNumber) {
        return {
          id: reservationId,
          status: 0, // 设置为可预约状态
          _originalStatus: reservation.status
        };
      }

      // 处理不同格式的状态 - 统一转为数字类型
      let status;
      if (typeof reservation.status === 'number') {
        // 数字类型，直接使用
        status = reservation.status;
      } else if (typeof reservation.status === 'string' && !isNaN(parseInt(reservation.status))) {
        // 数字字符串，转为数字
        status = parseInt(reservation.status);
      } else if (typeof reservation.status === 'string') {
        // 字符串类型，转换为对应的数字
        switch(reservation.status.toLowerCase()) {
          case 'reserved': status = 1; break;
          case 'checked_in':
          case 'occupied': status = 5; break; // 已占用状态转为签到完成状态
          case 'timeout': status = 3; break;
          case 'cancelled':
          case 'canceled': status = 4; break;
          case 'completed': status = 5; break;
          default: status = 0;
        }
      } else {
        // 未定义或其他情况，默认为0 (可预约)
        status = 0;
      }

      // 提取日期和时间范围
      let startTime = startTimeStr ? new Date(startTimeStr) : null;
      let endTime = endTimeStr ? new Date(endTimeStr) : null;
      let realStartTime = realStartTimeStr ? new Date(realStartTimeStr) : null;
      let timeoutAt = timeoutAtStr ? new Date(timeoutAtStr) : null;

      // 如果有实际开始时间，优先使用
      if (realStartTime && (status === 5 || status === RESERVATION_STATUS.COMPLETED)) {
        startTime = realStartTime;
      }

      // 格式化日期和时间 - 确保只显示日期或只显示时间
      const formattedDate = startTime ? formatDateTime(startTime, 'yyyy-MM-dd') : '未知日期';

      // 仅提取时间部分
      const formattedStartTime = startTime ? formatDateTime(startTime, 'HH:mm') : '未知';
      const formattedEndTime = endTime ? formatDateTime(endTime, 'HH:mm') : '未知';
      const formattedTimeRange = `${formattedStartTime} - ${formattedEndTime}`;
      const formattedTimeoutAt = timeoutAt ? formatDateTime(timeoutAt, 'yyyy-MM-dd HH:mm:ss') : '未知';

      const result = {
        id: reservationId,
        floorNumber,
        seatNumber,
        dateOnly: formattedDate,       // 仅日期
        timeRange: formattedTimeRange, // 仅时间
        timeoutAt: formattedTimeoutAt, // 超时时间
        startTime: startTime,
        endTime: endTime,
        status,
        // 为调试目的添加原始状态
        _originalStatus: reservation.status
      };

      return result;
    },
    // 格式化预约超时时间
    formatTimeoutAt(reservation) {
      if (!reservation) return '未知';

      // 嵌套结构
      if (reservation.reservation) {
        const timeoutAt = reservation.reservation.timeoutAt || reservation.reservation.timeout_at;
        if (timeoutAt) {
          return formatDateTime(new Date(timeoutAt), 'yyyy-MM-dd HH:mm:ss');
        }
      }

      // 扁平结构
      const timeoutAt = reservation.timeoutAt || reservation.timeout_at;
      if (timeoutAt) {
        return formatDateTime(new Date(timeoutAt), 'yyyy-MM-dd HH:mm:ss');
      }

      return '未知';
    },
    // 刷新数据
    refreshData() {
      this.loading = true;

      // 刷新预约信息
      this.fetchCurrentReservation().finally(() => {
        this.loading = false;
      });
    },
    // 签到
    async handleCheckIn() {
      try {
        this.loading = true;
        const result = await this.checkIn();
        this.loading = false;

        if (result.success) {
          this.$message.success('签到成功');

          // 强制刷新预约信息
          await this.fetchCurrentReservation();

          // 如果页面状态没有正确更新，可以强制刷新数据
          setTimeout(() => {
            this.fetchCurrentReservation();
          }, 1000);
        } else {
          this.$message.error(result.message || '签到失败');
        }
      } catch (error) {
        this.loading = false;
        console.error('签到失败:', error);
        this.$message.error('签到失败，请重试');
      }
    },
    // 取消预约
    async handleCancelReservation() {
      try {
        this.$confirm('确定要取消当前预约吗?', '提示', {
          confirmButtonText: '确定',
          cancelButtonText: '取消',
          type: 'warning'
        }).then(async () => {
          this.loading = true;
          const result = await this.cancelReservation();
          this.loading = false;

          if (result.success) {
            this.$message.success('预约已取消');
            this.fetchCurrentReservation();
          } else {
            this.$message.error(result.message || '取消预约失败');
          }
        }).catch(() => {});
      } catch (error) {
        this.loading = false;
        console.error('取消预约失败:', error);
        this.$message.error('取消预约失败，请重试');
      }
    },
    // 退座
    async handleCheckOut() {
      try {
        this.$confirm('确定要退座吗?', '提示', {
          confirmButtonText: '确定',
          cancelButtonText: '取消',
          type: 'warning'
        }).then(async () => {
          this.loading = true;
          const result = await this.checkOut();
          this.loading = false;

          if (result.success) {
            this.$message.success('已退座');
            this.fetchCurrentReservation();
          } else {
            this.$message.error(result.message || '退座失败');
          }
        }).catch(() => {});
      } catch (error) {
        this.loading = false;
        console.error('退座失败:', error);
        this.$message.error('退座失败，请重试');
      }
    },
    // 获取预约状态的显示文本
    getReservationStatusText(status) {
      return getReservationStatusText(status);
    },
    // 获取状态标签类型
    getStatusTagType(status) {
      return getReservationStatusTagType(status);
    },
    // 检查是否是"已预约"状态
    isReservedStatus(status) {
      // 检查是否等于1（预约成功）
      if (typeof status === 'number') return status === RESERVATION_STATUS.RESERVED;
      if (typeof status === 'string') {
        if (status === 'reserved') return true;
        if (!isNaN(parseInt(status))) return parseInt(status) === RESERVATION_STATUS.RESERVED;
      }
      return false;
    },

    // 检查是否是"已签到/使用中"状态
    isCheckedInStatus(status) {
      // 检查是否等于5（签到完成）
      if (typeof status === 'number') return status === RESERVATION_STATUS.COMPLETED;
      if (typeof status === 'string') {
        if (['completed', 'checked_in', 'occupied'].includes(status)) return true;
        if (!isNaN(parseInt(status))) return parseInt(status) === RESERVATION_STATUS.COMPLETED;
      }
      return false;
    },
  }
}
</script>

<style scoped>
.home-page {
  max-width: 1080px;
  margin: 0 auto;
}

.greet-bar {
  margin-bottom: 18px;
}

.greet-text {
  font-size: 22px;
  font-weight: 700;
  color: var(--rr-text);
}

.greet-sub {
  margin-top: 4px;
  font-size: 13px;
  color: var(--rr-text-sub);
}

.workbench {
  display: flex;
  gap: 18px;
  align-items: flex-start;
}

.wb-left {
  flex: 0 0 46%;
}

.wb-right {
  flex: 1;
  min-width: 0;
}

.panel-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--rr-text);
  margin-bottom: 10px;
  padding-left: 10px;
  border-left: 3px solid var(--rr-primary);
  line-height: 1.3;
}

.panel-title.with-more {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.status-card {
  min-height: 190px;
}

.empty-state {
  text-align: center;
  padding: 26px 0;
}

.empty-icon {
  font-size: 34px;
  color: var(--rr-text-sub);
}

.empty-text {
  margin: 8px 0 14px;
  color: var(--rr-text-sub);
}

.state-body {
  text-align: left;
}

.seat-big {
  font-size: 30px;
  font-weight: 700;
  color: var(--rr-primary);
  margin-bottom: 8px;
}

.seat-num {
  color: var(--rr-text);
}

.state-line {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.state-time {
  font-size: 13px;
  color: var(--rr-text-sub);
}

.state-actions {
  display: flex;
  gap: 8px;
}

.quick-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 12px;
  margin-bottom: 16px;
}

.quick-card {
  background: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  padding: 16px 6px;
  text-align: center;
  font-size: 13px;
  color: var(--rr-text);
  cursor: pointer;
  transition: all 0.2s;
}

.quick-card:hover {
  transform: translateY(-3px);
  box-shadow: 0 8px 18px rgba(31, 56, 46, 0.15);
  color: var(--rr-primary);
}

.q-icon {
  display: block;
  font-size: 24px;
  margin-bottom: 6px;
  color: var(--rr-primary);
}

.ai-card {
  min-height: 74px;
  margin-bottom: 16px;
}

.ai-idle {
  font-size: 13px;
  color: var(--rr-text-sub);
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}

.ai-answer {
  font-size: 13px;
  line-height: 1.7;
  color: var(--rr-text);
}

.notice-card {
  padding: 4px 0;
}

.notice-line {
  padding: 8px 4px;
  border-bottom: 1px solid #f2f4f6;
  font-size: 13px;
}

.notice-line:last-child {
  border-bottom: none;
}

.notice-name {
  font-weight: 600;
  margin-right: 8px;
  color: var(--rr-text);
}

.notice-content {
  color: var(--rr-text-sub);
}

.notice-empty {
  text-align: center;
  color: var(--rr-text-sub);
  padding: 14px 0;
}

@media (max-width: 992px) {
  .workbench {
    flex-direction: column;
  }
  .wb-left {
    flex: none;
    width: 100%;
  }
}
</style>