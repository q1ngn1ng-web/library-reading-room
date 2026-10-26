<template>
  <div class="seat-reservation-container">
    <div class="seat-page-layout">
    <!-- 左栏：我的预约记录 -->
    <aside class="history-panel">
      <div class="history-header">
        <h3>我的预约记录</h3>
        <el-button type="text" size="mini" icon="el-icon-refresh" @click="loadHistory">刷新</el-button>
      </div>
      <div v-loading="historyLoading" class="history-list">
        <div v-if="!historyLoading && historyList.length === 0" class="history-empty">
          暂无预约记录，选一个座位开始自习吧
        </div>
        <div v-for="item in historyList" :key="item.id" class="history-item">
          <div class="history-item-top">
            <span class="history-title">{{ formatHistoryDate(item.startTime) }}</span>
            <el-tag size="mini" :type="historyTagType(item.status)">{{ historyStatusText(item.status) }}</el-tag>
          </div>
          <div class="history-item-sub">
            {{ formatHistoryTime(item.startTime) }}
            <template v-if="item.endTime"> - {{ formatHistoryTime(item.endTime) }}</template>
            <span v-if="item.realStartTime">· 签到 {{ formatHistoryTime(item.realStartTime) }}</span>
            <span v-if="item.realEndTime">· 退座 {{ formatHistoryTime(item.realEndTime) }}</span>
          </div>
        </div>
        <div v-if="historyTotal > historyList.length" class="history-more">
          <el-button type="text" size="mini" :loading="historyLoading" @click="loadMoreHistory">加载更多</el-button>
        </div>
      </div>
    </aside>

    <!-- 右栏：楼层切换与座位图 -->
    <div class="seat-page-main">
    <!-- 楼层切换控制 -->
    <div class="floor-controls">
      <el-button
        v-for="floorNumber in totalFloors"
        :key="floorNumber"
        @click="changeFloor(floorNumber)"
        :type="currentFloor === floorNumber ? 'primary' : 'info'"
      >
        {{ floorNumber }}层
      </el-button>
    </div>

    <!-- 当前活跃预约提示 -->
    <el-alert
      v-if="isValidReservation(activeReservation)"
      type="info"
      :closable="false"
      show-icon
      style="margin-bottom: 20px;"
    >
      <template slot="title">
        您当前有一个预约:
        {{
          (activeReservation.floorNumber ||
          activeReservation.seat?.roomId ||
          '未知')
        }}楼
        {{
          (activeReservation.seatNumber ||
          activeReservation.seat?.number ||
          '未知')
        }}号座位
        <div class="reservation-date-info">{{ reservationDateInfo }}</div>
        <div class="reservation-time-info">{{ reservationTimeInfo }}</div>
        <el-button
          size="mini"
          type="danger"
          @click="cancelCurrentReservation"
          v-if="showCancelButton"
          style="margin-left: 10px;"
        >
          取消预约
        </el-button>
        <el-button
          size="mini"
          type="primary"
          @click="checkInCurrentReservation"
          v-if="showCheckInButton"
          style="margin-left: 10px;"
        >
          签到
        </el-button>
        <el-button
          size="mini"
          type="warning"
          @click="checkOutCurrentReservation"
          v-if="showCheckOutButton"
          style="margin-left: 10px;"
        >
          退座
        </el-button>
      </template>
    </el-alert>

    <div class="seat-map-header">
      <h2>{{ currentFloor }}层 座位预约</h2>
      <div class="seat-legend">
        <div class="legend-item">
          <div class="seat-icon seat-available"></div>
          <span>可预约</span>
        </div>
        <div class="legend-item">
          <div class="seat-icon seat-reserved"></div>
          <span>已预约</span>
        </div>
        <div class="legend-item">
          <div class="seat-icon seat-occupied"></div>
          <span>使用中</span>
        </div>
        <div class="legend-item">
          <div class="seat-icon seat-maintenance"></div>
          <span>维护中</span>
        </div>
      </div>
    </div>

    <!-- 座位地图 -->
    <div v-loading="loading" class="seat-map">
      <div
        v-for="seat in currentFloorSeats"
        :key="seat.id"
        class="seat"
        :class="getSeatClass(seat)"
        @click="handleSeatClick(seat)"
      >
        <div class="seat-number">{{ seat.seatNumber || seat.number }}</div>
      </div>
    </div>
    </div>
    </div>

    <!-- 座位详情对话框 -->
    <el-dialog
      title="座位详情"
      :visible.sync="showSeatDetailDialog"
      width="500px"
    >
      <div v-if="selectedSeat" class="seat-detail">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="座位号">
            {{ selectedSeat.seatNumber || selectedSeat.number }} ({{ selectedSeat.roomId || selectedSeat.room_id }}号)
          </el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="getStatusTagType(selectedSeat.status)">
              {{ getStatusText(selectedSeat.status) }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="位置" v-if="selectedSeat.position">
            {{ selectedSeat.position }}
          </el-descriptions-item>
          <el-descriptions-item label="预约人" v-if="selectedSeat.userId || selectedSeat.user_id">
            {{ selectedSeat.userName || selectedSeat.user_name || selectedSeat.userId || selectedSeat.user_id }}
          </el-descriptions-item>
          <el-descriptions-item label="下次可用时间" v-if="isSeatReservedOrInUse(selectedSeat)">
            {{ formatNextAvailableTime(selectedSeat) }}
          </el-descriptions-item>
        </el-descriptions>

        <div class="action-buttons" v-if="isSeatAvailable(selectedSeat)">
          <el-button type="primary" @click="openReservationDialog(selectedSeat)">
            预约此座位
          </el-button>
        </div>
      </div>
      <span slot="footer" class="dialog-footer">
        <el-button @click="showSeatDetailDialog = false">关闭</el-button>
      </span>
    </el-dialog>

    <!-- 预约对话框 -->
    <el-dialog
      :title="`预约${currentFloor}层${selectedSeat?.number || ''}号座位`"
      :visible.sync="showReservationDialog"
      width="500px"
    >
      <el-form :model="reservationForm" label-width="100px" :rules="reservationRules" ref="reservationForm">
        <el-form-item label="座位号">
          <el-input v-model="reservationForm.seatNumber" disabled></el-input>
        </el-form-item>
        <el-form-item label="预约日期" prop="date">
          <el-date-picker
            v-model="reservationForm.date"
            type="date"
            placeholder="选择日期"
            value-format="yyyy-MM-dd"
            :picker-options="dateOptions"
          ></el-date-picker>
        </el-form-item>
        <el-form-item label="时间段" required>
          <el-time-select
            v-model="reservationForm.startTime"
            :picker-options="{
              start: '08:00',
              step: '00:30',
              end: '21:30'
            }"
            placeholder="开始时间"
            style="width: 45%;"
          ></el-time-select>
          <span style="margin: 0 10px;">至</span>
          <el-time-select
            v-model="reservationForm.endTime"
            :picker-options="{
              start: '08:30',
              step: '00:30',
              end: '22:00',
              minTime: reservationForm.startTime
            }"
            placeholder="结束时间"
            style="width: 45%;"
          ></el-time-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input
            type="textarea"
            :rows="2"
            placeholder="请输入备注信息"
            v-model="reservationForm.remark"
          ></el-input>
        </el-form-item>
      </el-form>
      <span slot="footer" class="dialog-footer">
        <el-button @click="showReservationDialog = false">取 消</el-button>
        <el-button
          type="primary"
          @click="submitReservation"
          :loading="submitting"
        >确 定</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import { mapState, mapGetters, mapActions } from 'vuex'
import { getStatusText, getStatusTagType, getSeatClass, isSeatAvailable, SEAT_STATUS } from '@/utils/seatUtils'
import { combineDateTime, validateTimeRange, formatDateTime, getCurrentDateString } from '@/utils/dateUtils'
import { RESERVATION_STATUS, getReservationStatusText, getReservationStatusTagType } from '@/utils/reservationUtils'
import { getReservationHistory } from '@/api/seats'

export default {
  name: 'SeatReservation',
  data() {
    return {
      loading: false,
      historyList: [],
      historyTotal: 0,
      historyPage: 1,
      historyLoading: false,
      showReservationDialog: false,
      showSeatDetailDialog: false,
      submitting: false,
      selectedSeat: null,
      reservationForm: {
        userId: '',
        seatId: '',
        roomId: '',
        number: '',
        date: '',  // 初始化为空，将在created钩子中设置
        startTime: '',
        endTime: '',
        remark: ''
      },
      reservationRules: {
        date: [
          { required: true, message: '请选择预约日期', trigger: 'change' }
        ]
      },
      dateOptions: {
        disabledDate(time) {
          const today = new Date();
          today.setHours(0, 0, 0, 0);
          const tomorrow = new Date(today);
          tomorrow.setDate(today.getDate() + 1);
          return time.getTime() < today.getTime() || time.getTime() > tomorrow.getTime();
        }
      }
    }
  },
  computed: {
    ...mapState('seat', ['currentFloor', 'totalFloors', 'activeReservation']),
    ...mapGetters('seat', ['currentFloorSeats']),

    // 获取当前用户信息
    currentUser() {
      const userInfo = JSON.parse(localStorage.getItem('user') || '{}')

      return userInfo
    },

    // 格式化预约时间信息
    reservationTimeInfo() {
      if (!this.activeReservation) return '';

      // 检查是否是嵌套结构
      let reservation = this.activeReservation;
      if (this.activeReservation.reservation && typeof this.activeReservation.reservation === 'object') {
        reservation = {
          ...this.activeReservation.reservation,
          floorNumber: this.activeReservation.seat?.roomId,
          seatNumber: this.activeReservation.seat?.number
        };
      }

      // 获取开始结束时间
      const startTimeStr = reservation.startTime || reservation.start_time;
      const endTimeStr = reservation.endTime || reservation.end_time;
      const realStartTimeStr = reservation.realStartTime || reservation.real_start_time;

      let startTime = startTimeStr ? new Date(startTimeStr) : null;
      let endTime = endTimeStr ? new Date(endTimeStr) : null;
      let realStartTime = realStartTimeStr ? new Date(realStartTimeStr) : null;

      // 如果已签到，显示实际开始时间
      if ((reservation.status === 'checked_in' || reservation.status === 2) && realStartTime) {
        const formattedDate = formatDateTime(realStartTime, 'yyyy-MM-dd');
        const formattedStartTime = formatDateTime(realStartTime, 'HH:mm');
        const formattedEndTime = endTime ? formatDateTime(endTime, 'HH:mm') : '未知';
        // 显示日期和时间在不同的行
        return `签到时间: ${formattedStartTime} - ${formattedEndTime}`;
      } else {
        // 否则显示预约时间
        const formattedStartTime = startTime ? formatDateTime(startTime, 'HH:mm') : '未知';
        const formattedEndTime = endTime ? formatDateTime(endTime, 'HH:mm') : '未知';
        return `预约时间: ${formattedStartTime} - ${formattedEndTime}`;
      }
    },

    // 获取预约日期信息
    reservationDateInfo() {
      if (!this.activeReservation) return '';

      // 检查是否是嵌套结构
      let reservation = this.activeReservation;
      if (this.activeReservation.reservation && typeof this.activeReservation.reservation === 'object') {
        reservation = this.activeReservation.reservation;
      }

      // 获取日期
      const startTimeStr = reservation.startTime || reservation.start_time;
      const realStartTimeStr = reservation.realStartTime || reservation.real_start_time;

      // 如果已签到，优先显示签到日期
      if ((reservation.status === 'checked_in' || reservation.status === 2) && realStartTimeStr) {
        const realStartTime = new Date(realStartTimeStr);
        return `日期: ${formatDateTime(realStartTime, 'yyyy-MM-dd')}`;
      } else if (startTimeStr) {
        const startTime = new Date(startTimeStr);
        return `日期: ${formatDateTime(startTime, 'yyyy-MM-dd')}`;
      }

      return '日期: 未知';
    },

    // 开始时间选择器配置
    startTimeOptions() {
      // 获取当前时间
      const now = new Date();
      const currentHour = now.getHours();
      const currentMinute = now.getMinutes();

      // 选择当前时间后最近的30分钟时间点作为最早可选时间
      let minHour = currentHour;
      let minMinute = currentMinute >= 30 ? 30 : 0;

      // 如果当前时间已经超过本小时的30分钟点，进入下一小时
      if (currentMinute > 30) {
        minHour += 1;
        minMinute = 0;
      }

      // 如果时间已超过21:30，设置为最早的08:00，因为可能没有可选时间了
      if (minHour >= 21 && minMinute >= 30) {
        minHour = 8;
        minMinute = 0;
      }

      // 格式化为"HH:mm"格式，确保小于10的数字前面有0
      const minTime = `${minHour < 10 ? '0' + minHour : minHour}:${minMinute === 0 ? '00' : minMinute}`;

      // 判断是否为今天预约
      const isToday = this.reservationForm.date === this.getCurrentDateString();

      // 计算开始和结束时间
      const startTime = isToday ? minTime : '08:00';
      const endTime = '21:30'; // 最晚可预约到21:30

      console.log('时间选择配置:', {
        当前时间: `${currentHour}:${currentMinute}`,
        计算的最早时间: minTime,
        是否今天: isToday,
        开始时间: startTime,
        结束时间: endTime
      });

      // 如果是今天预约，使用当前时间后最近的30分钟点作为最早可选时间
      // 如果是明天预约，允许从8点开始选择
      return {
        start: startTime,
        step: '00:30',
        end: endTime
      };
    },

    // 是否显示签到按钮
    showCheckInButton() {
      if (!this.activeReservation) return false;

      // 嵌套结构
      if (this.activeReservation.reservation) {
        const status = this.activeReservation.reservation.status;
        return status === 'reserved' || status === 1;
      }

      // 扁平结构
      return this.activeReservation.status === 'reserved' || this.activeReservation.status === 1;
    },

    // 是否显示退座按钮
    showCheckOutButton() {
      if (!this.activeReservation) return false;

      // 嵌套结构
      if (this.activeReservation.reservation) {
        const status = this.activeReservation.reservation.status;
        return status === 'checked_in' || status === 5;
      }

      // 扁平结构
      return this.activeReservation.status === 'checked_in' || this.activeReservation.status === 5;
    },

    // 是否显示取消按钮
    showCancelButton() {
      if (!this.activeReservation) return false;

      // 嵌套结构
      if (this.activeReservation.reservation) {
        const status = this.activeReservation.reservation.status;
        return status === 'reserved' || status === 1;
      }

      // 扁平结构
      return this.activeReservation.status === 'reserved' || this.activeReservation.status === 1;
    }
  },
  // 初始化座位数据
  async created() {
    this.loading = true
    try {
      // 设置默认预约日期为今天
      this.reservationForm.date = this.getCurrentDateString();

      // 初始化楼层
      await this.initializeFloor(this.currentFloor || 1)
      console.log('当前总楼层数:', this.totalFloors)

      // 获取座位信息
      await this.fetchFloorSeats(this.currentFloor)
      // 加载预约历史
      this.loadHistory()
      // 启动超时检查
      this.startTimeoutChecker()
    } catch (error) {
      console.error('初始化座位数据失败:', error)
      this.$message.error('加载座位数据失败，请刷新页面重试')
    } finally {
      this.loading = false
    }
  },
  beforeDestroy() {
    // 停止超时检查
    this.stopTimeoutChecker()
  },
  methods: {
    ...mapActions('seat', [
      'initializeFloor',
      'changeFloor',
      'fetchFloorSeats',
      'reserveSeat',
      'cancelReservation',
      'checkIn',
      'checkOut',
      'startTimeoutChecker',
      'stopTimeoutChecker'
    ]),

    // 处理座位点击
    async handleSeatClick(seat) {
      this.selectedSeat = seat

      // 如果是已预约或使用中的座位，尝试获取更多预约信息
      if (this.isSeatReservedOrInUse(seat) && seat.reservationId) {
        try {
          // 这里假设有一个获取预约详情的API
          // 如果没有实际的API，可以注释掉此部分
          /*
          this.loading = true;
          const result = await this.$axios.get(`/reservation/${seat.reservationId}`);
          if (result.data && result.data.code === '0') {
            this.selectedSeat = {
              ...seat,
              reservationInfo: result.data.data
            };
          }
          */
        } catch (error) {
          console.error('获取预约详情失败:', error);
        } finally {
          this.loading = false;
        }
      }

      // 显示座位详情对话框
      this.showSeatDetailDialog = true
    },

    // 打开预约对话框
    openReservationDialog(seat) {
      if (!seat || !isSeatAvailable(seat)) {
        this.$message.warning('该座位不可预约')
        return
      }

      // 关闭座位详情对话框
      this.showSeatDetailDialog = false

      // 计算默认开始时间 - 使用当前时间向前取整到半小时
      const now = new Date();
      const hour = now.getHours();
      const minute = now.getMinutes() >= 30 ? 30 : 0;
      const defaultStartTime = `${hour < 10 ? '0' + hour : hour}:${minute === 0 ? '00' : minute}`;

      // 设置默认结束时间（开始时间1小时后）
      const endHour = minute === 30 ? hour + 1 : hour;
      const endMinute = minute === 30 ? 0 : 30;
      const defaultEndTime = `${endHour < 10 ? '0' + endHour : endHour}:${endMinute === 0 ? '00' : endMinute}`;

      // 设置预约表单
      this.reservationForm = {
        userId: this.currentUser.id,
        seatId: seat.id,
        roomId: seat.roomId || seat.room_id,
        seatNumber: seat.seatNumber || seat.number,
        date: this.getCurrentDateString(),
        startTime: '08:00', // 设置一个默认开始时间
        endTime: '09:00',   // 设置一个默认结束时间
        remark: ''
      }

      console.log('打开预约对话框，默认时间设置:', {
        开始时间: this.reservationForm.startTime,
        结束时间: this.reservationForm.endTime
      });

      // 显示预约对话框
      this.showReservationDialog = true

      // 监听日期变化，当日期改变时重置开始时间
      this.$watch('reservationForm.date', (newDate) => {
        // 如果选择的是明天，重置为早上8点
        if (newDate !== this.getCurrentDateString()) {
          this.reservationForm.startTime = '08:00';
          this.reservationForm.endTime = '09:00';
        } else {
          // 如果是今天，重置为当前时间后最近的半小时
          this.reservationForm.startTime = defaultStartTime;
          this.reservationForm.endTime = defaultEndTime;
        }
        console.log('日期改变，新时间:', {
          日期: newDate,
          开始时间: this.reservationForm.startTime,
          结束时间: this.reservationForm.endTime
        });
      });
    },

    // 记录时间选择器的焦点事件，用于调试
    logTimeSelection(type) {
      console.log(`${type} 选择器获得焦点`, {
        当前日期: this.reservationForm.date,
        当前开始时间: this.reservationForm.startTime,
        当前结束时间: this.reservationForm.endTime,
        时间选项: this.startTimeOptions
      });
    },

    // 提交预约
    async submitReservation() {
      if (!this.reservationForm.startTime || !this.reservationForm.endTime) {
        this.$message.warning('请选择预约时间段');
        return;
      }
      // 验证所选时间是否在当前时间之后
      const isValid = this.validateReservationTime();
      if (!isValid) {
        this.$message.warning('预约开始时间必须在当前时间之后');
        return;
      }
      if (!this.currentUser || !this.currentUser.id) {
        this.$message.error('用户信息不完整，请重新登录');
        return;
      }
      this.submitting = true
      try {
        // 构建预约数据 - 使用驼峰命名法匹配后端实体类字段
        const startTime = combineDateTime(this.reservationForm.date, this.reservationForm.startTime);
        const endTime = combineDateTime(this.reservationForm.date, this.reservationForm.endTime);

        // 计算最晚签到时间（预约开始时间后30分钟）
        const startDateTime = new Date(startTime);
        const timeoutAt = new Date(startDateTime.getTime() + 30 * 60 * 1000);

        const reservationData = {
          userId: this.currentUser.id, // 确保用户ID正确传递
          seatId: this.reservationForm.seatId,
          startTime: startTime,
          endTime: endTime,
          timeout_at: timeoutAt.toISOString(), // 添加最晚签到时间
          status: 0,  // 预约状态，可能需要根据后端定义设置
          // 以下字段可能不是必需的，但保留以便后端处理
          floorNumber: this.currentFloor,
          seatNumber: this.reservationForm.seatNumber,
          remark: this.reservationForm.remark
        }

        // 提交预约
        const result = await this.reserveSeat(reservationData)
        if (result.success) {
          this.$message.success('预约成功')
          this.showReservationDialog = false
          // 刷新座位数据
          this.fetchFloorSeats(this.currentFloor)
          this.loadHistory()
        } else {
          this.$message.error(result.message || '预约失败')
        }
      } catch (error) {
        console.error('提交预约失败:', error)
        this.$message.error('预约失败，请重试')
      } finally {
        this.submitting = false
      }
    },

    // 验证预约时间是否在当前时间之后
    validateReservationTime() {
      const now = new Date();
      const reservationDate = new Date(this.reservationForm.date);
      const [hours, minutes] = this.reservationForm.startTime.split(':').map(Number);

      reservationDate.setHours(hours, minutes, 0, 0);

      // 预约时间必须至少在当前时间5分钟之后
      const minReservationTime = new Date(now.getTime() + 5 * 60 * 1000);

      return reservationDate > minReservationTime;
    },

    // 取消当前预约
    async cancelCurrentReservation() {
      try {
        this.$confirm('确定要取消当前预约吗?', '提示', {
          confirmButtonText: '确定',
          cancelButtonText: '取消',
          type: 'warning'
        }).then(async () => {
          const result = await this.cancelReservation()
          if (result.success) {
            this.$message.success('预约已取消')
            // 刷新座位数据
            this.fetchFloorSeats(this.currentFloor)
            this.loadHistory()
          } else {
            this.$message.error(result.message || '取消预约失败')
          }
        }).catch(() => {})
      } catch (error) {
        console.error('取消预约失败:', error)
        this.$message.error('取消预约失败，请重试')
      }
    },

    // 签到当前预约
    async checkInCurrentReservation() {
      try {
        const result = await this.checkIn()
        if (result.success) {
          this.$message.success('签到成功')
          // 刷新座位数据
          this.fetchFloorSeats(this.currentFloor)
          this.loadHistory()
        } else {
          this.$message.error(result.message || '签到失败')
        }
      } catch (error) {
        console.error('签到失败:', error)
        this.$message.error('签到失败，请重试')
      }
    },

    // 退座
    async checkOutCurrentReservation() {
      try {
        this.$confirm('确定要退座吗?', '提示', {
          confirmButtonText: '确定',
          cancelButtonText: '取消',
          type: 'warning'
        }).then(async () => {
          const result = await this.checkOut()
          if (result.success) {
            this.$message.success('已退座')
            // 刷新座位数据
            this.fetchFloorSeats(this.currentFloor)
            this.loadHistory()
          } else {
            this.$message.error(result.message || '退座失败')
          }
        }).catch(() => {})
      } catch (error) {
        console.error('退座失败:', error)
        this.$message.error('退座失败，请重试')
      }
    },

    // ===== 预约历史侧栏 =====
    // 状态文案/标签对齐后端 ReservationStatus 枚举（1成功/3超时/4取消/5已签到/6完成/7作废）
    historyStatusText(status) {
      const map = { 1: '预约中', 2: '失败', 3: '已超时', 4: '已取消', 5: '使用中', 6: '已完成', 7: '已作废' }
      return map[Number(status)] || '未知'
    },
    historyTagType(status) {
      const map = { 1: 'primary', 2: 'info', 3: 'warning', 4: 'info', 5: 'success', 6: 'success', 7: 'info' }
      return map[Number(status)] || 'info'
    },
    formatHistoryDate(ts) {
      return ts ? String(ts).slice(0, 10) : '-'
    },
    formatHistoryTime(ts) {
      return ts ? String(ts).slice(11, 16) : '-'
    },
    async loadHistory() {
      this.historyLoading = true
      try {
        const res = await getReservationHistory({ page: 1, size: 10 })
        if (res.code === '0' && res.data) {
          this.historyList = res.data.list || []
          this.historyTotal = res.data.total || 0
          this.historyPage = 1
        }
      } catch (error) {
        // 历史记录加载失败不阻塞主流程
      } finally {
        this.historyLoading = false
      }
    },
    async loadMoreHistory() {
      this.historyLoading = true
      try {
        const next = this.historyPage + 1
        const res = await getReservationHistory({ page: next, size: 10 })
        if (res.code === '0' && res.data) {
          this.historyList = this.historyList.concat(res.data.list || [])
          this.historyTotal = res.data.total || 0
          this.historyPage = next
        }
      } catch (error) {
        // 历史记录加载失败不阻塞主流程
      } finally {
        this.historyLoading = false
      }
    },

    // 检查预约是否有效
    isValidReservation(reservation) {
      if (!reservation || typeof reservation !== 'object' || Array.isArray(reservation)) {
        return false;
      }

      // 检查是否是嵌套结构
      if (reservation.reservation && typeof reservation.reservation === 'object' && reservation.seat && typeof reservation.seat === 'object') {
        const reservationData = reservation.reservation;
        const seatData = reservation.seat;

        return reservationData.id &&
          seatData.roomId &&
          seatData.number;
      }

      // 扁平结构检查
      return reservation &&
        typeof reservation === 'object' &&
        !Array.isArray(reservation) &&
        (reservation.floorNumber || reservation.roomId) &&
        (reservation.seatNumber || reservation.number) &&
        (reservation.reservationId || reservation.id);
    },

    // 导出工具函数供模板使用
    getStatusText,
    getStatusTagType,
    getSeatClass,
    formatDateTime,
    isSeatAvailable,

    // 获取当前日期字符串，格式为yyyy-MM-dd
    getCurrentDateString() {
      const date = new Date();
      const year = date.getFullYear();
      const month = (date.getMonth() + 1).toString().padStart(2, '0');
      const day = date.getDate().toString().padStart(2, '0');
      return `${year}-${month}-${day}`;
    },

    formatNextAvailableTime(seat) {
      if (!seat) return '未知';

      // 尝试获取结束时间
      const endTimeStr = seat.endTime || seat.end_time;
      if (!endTimeStr) {
        // 如果没有结束时间，尝试从reservationInfo获取
        if (seat.reservationInfo && seat.reservationInfo.endTime) {
          return formatDateTime(new Date(seat.reservationInfo.endTime), 'yyyy-MM-dd HH:mm');
        }
        return '未知';
      }

      // 格式化结束时间
      const endTime = new Date(endTimeStr);
      const formattedTime = formatDateTime(endTime, 'yyyy-MM-dd HH:mm');

      const now = new Date();
      const diff = endTime.getTime() - now.getTime();

      // 如果预约结束时间已过但座位还未更新状态
      if (diff <= 0) {
        return '预期已可用';
      }

      // 计算剩余时间（小时和分钟）
      const hours = Math.floor(diff / (1000 * 60 * 60));
      const minutes = Math.floor((diff % (1000 * 60 * 60)) / (1000 * 60));

      let timeLeft = '';
      if (hours > 0) {
        timeLeft = `约${hours}小时${minutes > 0 ? minutes + '分钟' : ''}后可用`;
      } else {
        timeLeft = `约${minutes}分钟后可用`;
      }

      return `${formattedTime} (${timeLeft})`;
    },

    isSeatReservedOrInUse(seat) {
      if (!seat) return false;

      // 处理数字状态码
      if (typeof seat.status === 'number') {
        // 通常1=预约成功，2=使用中
        return seat.status === 1 || seat.status === 2 || seat.status === 5;
      }

      // 处理字符串状态码
      if (typeof seat.status === 'string') {
        const status = seat.status.toLowerCase();
        return status === 'reserved' || status === 'checked_in' || status === 'occupied' || status === 'in_use';
      }

      return false;
    }
  }
}
</script>

<style scoped>
.seat-reservation-container {
  max-width: 1280px;
  margin: 0 auto;
  padding: 20px 24px;
}

/* 楼层切换：分段胶囊样式 */
.floor-controls {
  margin-bottom: 20px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  background: #fff;
  border-radius: 24px;
  padding: 8px 12px;
  box-shadow: var(--rr-shadow);
  width: fit-content;
}

.floor-controls .el-button {
  border: none;
  border-radius: 18px;
  padding: 9px 20px;
  background: transparent;
  color: var(--rr-text-sub);
  font-weight: 600;
}

.floor-controls .el-button--info {
  background: transparent;
  color: var(--rr-text-sub);
}

.floor-controls .el-button--info:hover,
.floor-controls .el-button--info:focus {
  background: #f2f6f4;
  color: var(--rr-primary);
}

.floor-controls .el-button--primary {
  background: var(--rr-primary);
  color: #fff;
  box-shadow: 0 4px 10px rgba(47, 111, 79, 0.3);
}

.floor-controls .el-button--primary:hover,
.floor-controls .el-button--primary:focus {
  background: var(--rr-primary-light);
}

.seat-map-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}

.seat-map-header h2 {
  margin: 0;
  font-size: 20px;
  color: var(--rr-text);
  padding-left: 12px;
  border-left: 4px solid var(--rr-primary);
  line-height: 1.3;
}

.seat-legend {
  display: flex;
  gap: 15px;
  background: #fff;
  border-radius: 20px;
  padding: 6px 14px;
  box-shadow: var(--rr-shadow);
}

.legend-item {
  display: flex;
  align-items: center;
  margin-right: 10px;
  font-size: 13px;
  color: var(--rr-text-sub);
}

.seat-icon {
  width: 18px;
  height: 18px;
  border-radius: 5px;
  margin-right: 5px;
}

.seat-map {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(80px, 1fr));
  gap: 16px;
  margin-top: 0;
  padding: 24px;
  background-color: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  min-height: 240px;
}

.seat {
  position: relative;
  width: 80px;
  height: 80px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: all 0.25s ease;
  box-shadow: 0 2px 6px rgba(31, 56, 46, 0.12);
  font-weight: bold;
}

.seat:hover {
  transform: translateY(-4px);
  box-shadow: 0 8px 16px rgba(31, 56, 46, 0.18);
}

.seat:before {
  content: "";
  position: absolute;
  top: -8px;
  left: 50%;
  transform: translateX(-50%);
  width: 16px;
  height: 8px;
  background-color: inherit;
  border-radius: 4px 4px 0 0;
}

.seat-number {
  font-weight: bold;
  font-size: 16px;
  text-shadow: 0 1px 2px rgba(0, 0, 0, 0.15);
}

.seat-available {
  background: linear-gradient(145deg, #6fbf73, #4f9e58);
  color: white;
}

.seat-reserved {
  background: linear-gradient(145deg, #f0b352, #dd9a34);
  color: white;
}

.seat-occupied {
  background: linear-gradient(145deg, #8a97a8, #6b7a8d);
  color: white;
}

.seat-maintenance {
  background: repeating-linear-gradient(
    45deg,
    #c9cdd4,
    #c9cdd4 8px,
    #b4b9c2 8px,
    #b4b9c2 16px
  );
  color: #5a5f68;
}

.seat-maintenance:hover {
  cursor: not-allowed;
  transform: none;
}

.seat-detail {
  padding: 10px;
}

.action-buttons {
  margin-top: 20px;
  display: flex;
  justify-content: center;
}

.reservation-date-info {
  font-size: 14px;
  margin: 5px 0;
  color: #606266;
  font-weight: bold;
}

.reservation-time-info {
  font-size: 14px;
  margin: 5px 0;
  color: #606266;
}

/* ===== 左右两栏布局：左历史侧栏 + 右座位图 ===== */
.seat-page-layout {
  display: flex;
  gap: 20px;
  align-items: flex-start;
}

.seat-page-main {
  flex: 1;
  min-width: 0;
}

.history-panel {
  flex: 0 0 300px;
  background-color: #fff;
  border-radius: 8px;
  padding: 16px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.06);
  position: sticky;
  top: 20px;
  max-height: calc(100vh - 60px);
  overflow-y: auto;
}

.history-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}

.history-header h3 {
  margin: 0;
  font-size: 16px;
  color: var(--rr-text);
  padding-left: 10px;
  border-left: 3px solid var(--rr-primary);
  line-height: 1.3;
}

.history-item {
  padding: 10px 8px;
  border-bottom: 1px solid #f0f2f4;
  border-radius: 8px;
  transition: background 0.2s;
}

.history-item:hover {
  background: #f7faf8;
}

.history-item:last-child {
  border-bottom: none;
}

.history-item-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.history-title {
  font-weight: 600;
  font-size: 14px;
  color: #303133;
}

.history-item-sub {
  color: #909399;
  font-size: 12px;
  margin-top: 4px;
}

.history-item-sub span {
  margin-left: 6px;
}

.history-empty {
  color: #909399;
  font-size: 13px;
  text-align: center;
  padding: 24px 0;
}

.history-more {
  text-align: center;
  padding-top: 6px;
}

@media (max-width: 992px) {
  .seat-page-layout {
    flex-direction: column;
  }
  .history-panel {
    flex: none;
    width: 100%;
    position: static;
    max-height: none;
    order: 2;
  }
  .seat-page-main {
    order: 1;
    width: 100%;
  }
}
</style>