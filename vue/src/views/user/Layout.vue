<template>
  <el-container>
    <el-header>
      <div class="header-content">
        <div class="logo">图书馆阅览室系统</div>
        <div class="user-info">
          <el-dropdown @command="handleCommand">
            <span class="el-dropdown-link">
              <el-avatar size="small" :src="resolveAvatar(userInfo.avatar)"></el-avatar>
              {{ userInfo.nickname || userInfo.username }}<i class="el-icon-arrow-down el-icon--right"></i>
            </span>
            <el-dropdown-menu slot="dropdown">
              <el-dropdown-item command="person">
                <i class="el-icon-user"></i>个人信息
              </el-dropdown-item>
              <el-dropdown-item command="password">修改密码</el-dropdown-item>
              <el-dropdown-item command="logout">退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </el-dropdown>
        </div>
      </div>
    </el-header>

    <el-container>
      <el-aside width="200px">
        <el-menu
          :default-active="activeMenu"
          class="el-menu-vertical"
          @select="handleSelect">
          <el-menu-item index="home">
            <i class="el-icon-s-home"></i>
            <span slot="title">首页</span>
          </el-menu-item>
          <el-menu-item index="seat-reservation">
            <i class="el-icon-s-grid"></i>
            <span slot="title">座位预约</span>
          </el-menu-item>
          <el-menu-item index="chat-rooms">
            <i class="el-icon-chat-dot-round"></i>
            <span slot="title">聊天室</span>
          </el-menu-item>
          <el-menu-item index="history">
            <i class="el-icon-document"></i>
            <span slot="title">预约记录</span>
          </el-menu-item>
          <el-menu-item index="notices">
            <i class="el-icon-bell"></i>
            <span slot="title">公告中心</span>
          </el-menu-item>
          <el-menu-item index="my-feedback">
            <i class="el-icon-warning-outline"></i>
            <span slot="title">我的举报</span>
          </el-menu-item>
          <el-menu-item index="assistant">
            <i class="el-icon-magic-stick"></i>
            <span slot="title">AI 助手</span>
          </el-menu-item>
          <el-menu-item index="person">
            <i class="el-icon-user"></i>
            <span slot="title">个人信息</span>
          </el-menu-item>
        </el-menu>
      </el-aside>

      <el-main>
        <!-- 使用路由视图 -->
        <router-view v-if="!currentView || currentView === 'router'"></router-view>

        <!-- 根据选中的菜单显示不同内容 -->
        <component
          :is="currentView"
          v-else-if="currentView !== 'password' && currentView !== 'Person'"
        ></component>

        <change-password
          v-else-if="currentView === 'password'"
          role="user"
          :userData=this.userInfo
          @password-changed="handlePasswordChanged"
        />

        <person
          v-else-if="currentView === 'Person'"
          :userData=this.userInfo
          @profile-updated="handleProfileUpdated"
        />
      </el-main>
    </el-container>
  </el-container>
</template>

<script>
import ChangePassword from '@/components/ChangePassword.vue'
import Home from '@/views/user/Home.vue'
import Person from '@/views/user/Profile.vue'
import { resolveAvatar } from '@/utils/avatar'

export default {
  name: 'Layout',
  components: {
    ChangePassword,
    Home,
    Person
  },
  data() {
    return {
      userInfo: null,
      activeMenu: 'home',
      currentView: 'router'
    }
  },
  created() {
    // 获取用户信息
    this.loadUserInfo();

    // 根据当前路由设置激活的菜单
    const path = this.$route.path;
    if (path.includes('chat-room')) {
      this.activeMenu = 'chat-rooms';
    } else if (path.includes('seat-reservation')) {
      this.activeMenu = 'seat-reservation';
    } else if (path.includes('history')) {
      this.activeMenu = 'history';
    } else if (path.includes('notices')) {
      this.activeMenu = 'notices';
    } else if (path.includes('my-feedback')) {
      this.activeMenu = 'my-feedback';
    } else if (path.includes('person')) {
      this.activeMenu = 'person';
    } else if (path.includes('assistant')) {
      this.activeMenu = 'assistant';
    } else {
      this.activeMenu = 'home';
    }

    // 监听全局用户信息更新事件
    this.$bus.$on('user-updated', this.loadUserInfo);
  },
  methods: {
    resolveAvatar,
    // 加载最新的用户信息
    loadUserInfo() {
      const userInfo = localStorage.getItem('user');
      if (userInfo) {
        this.userInfo = JSON.parse(userInfo);
      }
    },
    handleSelect(key) {
      this.activeMenu = key
      // 设置为路由视图模式，确保router-view能够正确显示，加了这一行才能在进入profile的时候，能够顺利切换到座位预约和聊天室的界面
      this.currentView = 'router'

      // 根据菜单项进行路由跳转
      switch(key) {
        case 'home':
          this.$router.push('/')
          break
        case 'seat-reservation':
          this.$router.push('/seat-reservation')
          break
        case 'chat-rooms':
          this.$router.push('/chat-rooms')
          break
        case 'history':
          this.$router.push('/history')
          break
        case 'notices':
          this.$router.push('/notices')
          break
        case 'my-feedback':
          this.$router.push('/my-feedback')
          break
        case 'assistant':
          this.$router.push('/assistant')
          break
        case 'person':
          this.$router.push('/person')
          break
        case 'notice':
          this.$router.push('/notice')
          break
      }
    },
    handleCommand(command) {
      switch(command) {
        case 'person':
          // 与侧边栏"个人信息"统一走路由，保证菜单高亮一致
          this.currentView = 'router'
          this.$router.push('/person')
          break
        case 'password':
          this.currentView = 'password'
          break
        case 'logout':
          this.handleLogout()
          break
      }
    },
    handleLogout() {
      this.$confirm('确认退出登录吗?', '提示', {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning'
      }).then(() => {
        localStorage.removeItem('user')
        localStorage.removeItem('user-token')
        // 当前预约是上一个账号的状态：不清掉，同一浏览器换账号登录后会被路由守卫误判为"有预约"
        localStorage.removeItem('activeReservation')
        this.$router.push('/login')
        this.$message.success('已退出登录')
      }).catch(() => {})
    },
    handlePasswordChanged() {
      this.$message.success('密码修改成功')
      this.$router.push('/') // 修改成功后返回首页
      this.activeMenu = 'home'
    },
    handleProfileUpdated() {
      // 更新本地存储的用户信息
      const userInfo = localStorage.getItem('user')
      if (userInfo) {
        this.userInfo = JSON.parse(userInfo)
      }
      this.$message.success('个人信息更新成功')
      this.$router.push('/')
      this.activeMenu = 'home'
    },
  },
  watch: {
    // 监听路由变化，更新菜单激活状态
    '$route'(to) {
      if (to.path.includes('chat-room') || to.path.includes('chat-rooms')) {
        this.activeMenu = 'chat-rooms';
      } else if (to.path.includes('seat-reservation')) {
        this.activeMenu = 'seat-reservation';
      } else if (to.path.includes('history')) {
        this.activeMenu = 'history';
      } else if (to.path.includes('notices')) {
        this.activeMenu = 'notices';
      } else if (to.path.includes('my-feedback')) {
        this.activeMenu = 'my-feedback';
      } else if (to.path.includes('person')) {
        this.activeMenu = 'person';
      } else if (to.path.includes('assistant')) {
        this.activeMenu = 'assistant';
      } else if (to.path === '/' || to.path === '') {
        this.activeMenu = 'home';
      }
    }
  },
  beforeDestroy() {
    // 清理事件监听
    this.$bus.$off('user-updated', this.loadUserInfo);
  }
}
</script>

<style scoped>
.el-container {
  height: 100vh;
}
.el-header {
  background-color: #fff;
  color: var(--rr-text);
  line-height: 60px;
  border-bottom: 1px solid #ebeef2;
  box-shadow: 0 1px 4px rgba(31, 56, 46, 0.04);
  z-index: 5;
}
.header-content {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 0 24px;
}
.logo {
  font-size: 18px;
  font-weight: 700;
  color: var(--rr-primary);
  display: flex;
  align-items: center;
  gap: 8px;
}
.logo::before {
  content: "";
  display: inline-block;
  width: 8px;
  height: 22px;
  border-radius: 4px;
  background: linear-gradient(180deg, var(--rr-primary-light), var(--rr-primary));
}
.user-info {
  color: var(--rr-text);
  display: flex;
  align-items: center;
}
.el-dropdown-link {
  color: var(--rr-text);
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.el-aside {
  background-color: #fff;
  border-right: 1px solid #ebeef2;
  padding-top: 12px;
}
.el-menu {
  border-right: none;
  background: transparent;
}
.el-menu-item {
  height: 48px;
  line-height: 48px;
  margin: 4px 10px;
  border-radius: 10px;
  color: var(--rr-text);
}
.el-menu-item:hover {
  background-color: #f2f6f4;
}
.el-menu-item.is-active {
  background-color: var(--rr-primary-bg);
  color: var(--rr-primary);
  font-weight: 600;
}
.el-main {
  background-color: var(--rr-bg);
  padding: 20px;
}
</style>