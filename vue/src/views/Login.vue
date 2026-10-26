<template>
  <div class="login-container">
    <div class="login-card">
      <div class="login-brand">
        <div class="login-logo">阅</div>
        <div class="login-title">图书馆阅览室系统</div>
        <div class="login-subtitle">安静阅读 · 从一个座位开始</div>
      </div>
      <el-form :model="loginForm" class="login-form">
        <!-- 添加用户类型选择 -->
        <el-form-item>
          <el-radio-group v-model="loginForm.userType" class="login-role">
            <el-radio label="user">普通用户</el-radio>
            <el-radio label="admin">管理员</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item>
          <el-input
            v-model="loginForm.username"
            prefix-icon="el-icon-user"
            placeholder="请输入用户名"
          ></el-input>
        </el-form-item>
        <el-form-item>
          <el-input
            v-model="loginForm.password"
            show-password
            prefix-icon="el-icon-lock"
            placeholder="请输入密码"
            @keyup.enter.native="login()"
          ></el-input>
        </el-form-item>
        <el-form-item>
          <div class="login-captcha">
            <el-input
              v-model="loginForm.verCode"
              prefix-icon="el-icon-key"
              placeholder="请输入验证码"
              @keyup.enter.native="login()"
            ></el-input>
            <img
              :src="captchaUrl"
              title="点击刷新验证码"
              @click="clickImg()"
            />
          </div>
        </el-form-item>
        <el-form-item>
          <el-button
            class="login-button"
            type="primary"
            :loading="loginLoading"
            @click="login()"
            >登 录</el-button
          >
        </el-form-item>
        <div class="login-register" v-if="loginForm.userType === 'user'">
          <span>还没有账号？</span
          ><a href="javascript:void(0)" @click="navRegister">点击注册</a>
        </div>
      </el-form>
    </div>
  </div>
</template>

<script>
import request from "@/utils/request";

export default {
  name: "Login",

  data() {
    return {
      loginForm: {
        userType: 'user', // 默认为普通用户
        username: '',
        password: '',
        verCode: ''
      },
      loginLoading: false,
      captchaUrl: "",
      key: "",
      baseURL: process.env.VUE_APP_BASE_API,
    };
  },
  // 页面加载的时候，做一些事情，在created里面
  created() {
    this.key = Math.random();
    this.captchaUrl = `${this.baseURL}/captcha?key=` + this.key;
  },
  // 定义一些页面上控件出发的事件调用的方法
  methods: {
    login() {
      if (this.loginLoading) return;
      this.loginLoading = true;
      // request 实例已带 baseURL（/api），这里只需相对路径，手动再拼会变成 /api/api/
      const url = `/${this.loginForm.userType}/login?key=${this.key}`;
    request.post(url, this.loginForm).then((res) => {
      if (res.code === "0") {
        this.$message.success(this.loginForm.userType === "user" ? "用户登录成功" : "管理员登录成功");

        localStorage.setItem(this.loginForm.userType, JSON.stringify(res.data));

        if (this.loginForm.userType === "admin") {
          localStorage.setItem('admin-token', res.data.token);
            this.$router.push("/admin");
        } else {
          localStorage.setItem('user-token', res.data.token);
            this.$router.push("/");
          }
      } else {
        this.$message.error(res.msg);
        this.key = Math.random();
        this.captchaUrl = `${this.baseURL}/captcha?key=${this.key}`;
      }
    }).finally(() => {
      this.loginLoading = false;
    });
  },
    clickImg() {
      this.key = Math.random();
      this.captchaUrl = `${this.baseURL}/captcha?key=${this.key}`;
    },
    navRegister() {
      this.$router.push("/register");
    },
  },
};
</script>

<style scoped>
.login-container {
  height: 100vh;
  overflow: hidden;
  background-image:
    linear-gradient(135deg, rgba(31, 56, 46, 0.72), rgba(47, 111, 79, 0.45)),
    url("@/assets/login_bg.jpg");
  background-size: cover;
  background-position: center;
  display: flex;
  align-items: center;
  justify-content: center;
}

.login-card {
  width: 400px;
  background: #fff;
  border-radius: 16px;
  box-shadow: 0 12px 40px rgba(15, 35, 27, 0.35);
  padding: 36px 40px 28px;
}

.login-brand {
  text-align: center;
  margin-bottom: 20px;
}

.login-logo {
  width: 52px;
  height: 52px;
  margin: 0 auto 10px;
  border-radius: 14px;
  background: linear-gradient(135deg, var(--rr-primary-light), var(--rr-primary));
  color: #fff;
  font-size: 26px;
  font-weight: 700;
  line-height: 52px;
  box-shadow: 0 6px 16px rgba(47, 111, 79, 0.35);
}

.login-title {
  font-size: 20px;
  font-weight: 700;
  color: var(--rr-text);
}

.login-subtitle {
  margin-top: 4px;
  font-size: 13px;
  color: var(--rr-text-sub);
}

.login-form {
  margin-top: 6px;
}

.login-role {
  display: flex;
  justify-content: center;
  width: 100%;
  margin-bottom: 2px;
}

.login-captcha {
  display: flex;
  align-items: center;
  gap: 10px;
}

.login-captcha .el-input {
  flex: 1;
}

.login-captcha img {
  width: 132px;
  height: 38px;
  border-radius: 6px;
  cursor: pointer;
  border: 1px solid #ebeef2;
}

.login-button {
  width: 100%;
  margin-top: 4px;
  letter-spacing: 6px;
  font-size: 15px;
}

.login-register {
  text-align: center;
  font-size: 14px;
  color: var(--rr-text-sub);
}

.login-register a {
  color: var(--rr-primary);
  text-decoration: none;
  margin-left: 4px;
}

.login-register a:hover {
  text-decoration: underline;
}
</style>