<template>
  <div id="app">
    <router-view />
  </div>
</template>

<script>
import { mapActions } from 'vuex'

export default {
  name: 'App',
  methods: {
    ...mapActions('seat', ['fetchCurrentReservation']),
  },
  created() {
    // 应用启动时获取当前预约状态，确保聊天室访问权限正确设置。
    // 只有读者端才有"当前预约"：管理端没有读者令牌，这个请求会以 401 触发统一登出，
    // 把管理员也踢回登录页；登录页本身没有令牌，同样不该发。
    if (localStorage.getItem('user-token')) {
      this.fetchCurrentReservation().catch(error => {
        console.error('获取当前预约状态失败:', error)
      })
    }
  }
}
</script>

<style>
/* ===== 全站设计变量（图书馆墨绿）===== */
:root {
  --rr-primary: #2f6f4f;        /* 品牌墨绿 */
  --rr-primary-light: #3d8a63;  /* 悬停变亮 */
  --rr-primary-bg: #e9f3ee;     /* 品牌浅底（选中/高亮背景） */
  --rr-bg: #f4f6f8;             /* 页面浅灰背景 */
  --rr-card: #ffffff;           /* 卡片 */
  --rr-text: #303133;
  --rr-text-sub: #909399;
  --rr-radius: 12px;
  --rr-shadow: 0 2px 12px rgba(31, 56, 46, 0.08);
}

html, body {
  margin: 0;
  padding: 0;
  background-color: var(--rr-bg);
  font-family: "Helvetica Neue", Helvetica, "PingFang SC", "Hiragino Sans GB",
    "Microsoft YaHei", "微软雅黑", Arial, sans-serif;
  -webkit-font-smoothing: antialiased;
}

/* 卡片统一：白底、圆角、柔和阴影、去硬边框 */
.el-card {
  border: none;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
}

/* 弹窗圆角 */
.el-dialog {
  border-radius: var(--rr-radius);
}

/* 提示条圆角 */
.el-alert {
  border-radius: var(--rr-radius);
}

/* 主按钮统一品牌色（覆盖 Element 默认蓝） */
.el-button--primary {
  background-color: var(--rr-primary);
  border-color: var(--rr-primary);
}
.el-button--primary:hover,
.el-button--primary:focus {
  background-color: var(--rr-primary-light);
  border-color: var(--rr-primary-light);
}
.el-button--primary.is-plain {
  color: var(--rr-primary);
  background: var(--rr-primary-bg);
  border-color: rgba(47, 111, 79, 0.35);
}
.el-button--primary.is-plain:hover,
.el-button--primary.is-plain:focus {
  background-color: var(--rr-primary);
  border-color: var(--rr-primary);
  color: #fff;
}
</style>