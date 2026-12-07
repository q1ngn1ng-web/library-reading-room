<template>
  <div class="profile-management">
    <h2>个人中心</h2>

    <el-row :gutter="20">
      <!-- 左侧头像卡片 -->
      <el-col :span="8">
        <el-card shadow="hover" class="avatar-card">
          <div class="avatar-container">
            <el-avatar :size="120" :src="resolveAvatar(form.avatar)"></el-avatar>
            <h3>{{ form.nickname || form.username || '管理员' }}</h3>
            <p>{{ form.role === 2 ? '超级管理员' : '管理员' }}</p>
          </div>

          <el-upload
            class="avatar-uploader"
            :http-request="uploadAvatar"
            :show-file-list="false"
            :before-upload="beforeAvatarUpload">
            <el-button type="primary" size="small">更换头像</el-button>
          </el-upload>
        </el-card>
      </el-col>

      <!-- 右侧信息表单 -->
      <el-col :span="16">
        <el-card shadow="hover">
          <div slot="header">
            <span>基本信息</span>
          </div>

          <!-- 管理员账号只有用户名、昵称、头像三项；用户名是登录凭据，不允许在这里改 -->
          <el-form :model="form" :rules="rules" ref="form" label-width="80px">
            <el-form-item label="用户名">
              <el-input :value="form.username" disabled></el-input>
            </el-form-item>

            <el-form-item label="昵称" prop="nickname">
              <el-input v-model="form.nickname" maxlength="20" show-word-limit></el-input>
            </el-form-item>

            <el-form-item>
              <el-button type="primary" @click="updateProfile">保存修改</el-button>
            </el-form-item>
          </el-form>
        </el-card>

        <el-card shadow="hover" style="margin-top: 20px;">
          <div slot="header">
            <span>修改密码</span>
          </div>

          <el-form :model="passwordForm" :rules="passwordRules" ref="passwordForm" label-width="100px">
            <el-form-item label="原密码" prop="password">
              <el-input v-model="passwordForm.password" type="password" show-password></el-input>
            </el-form-item>

            <el-form-item label="新密码" prop="newPassword">
              <el-input v-model="passwordForm.newPassword" type="password" show-password></el-input>
            </el-form-item>

            <el-form-item label="确认新密码" prop="confirmPassword">
              <el-input v-model="passwordForm.confirmPassword" type="password" show-password></el-input>
            </el-form-item>

            <el-form-item>
              <el-button type="primary" @click="updatePassword">修改密码</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script>
import request from '@/utils/request'
import { uploadFile, validateImageFile } from '@/utils/upload'
import { resolveAvatar } from '@/utils/avatar'

export default {
  name: 'ProfileManagement',
  props: {
    adminInfo: {
      type: Object,
      required: true
    }
  },
  data() {
    // 密码确认验证
    const validatePass = (rule, value, callback) => {
      if (value === '') {
        callback(new Error('请再次输入密码'))
      } else if (value !== this.passwordForm.newPassword) {
        callback(new Error('两次输入密码不一致!'))
      } else {
        callback()
      }
    }

    return {
      defaultAvatar: require('@/assets/default-avatar.png'),
      form: {
        id: null,
        username: '',
        nickname: '',
        avatar: '',
        role: 1
      },
      rules: {
        nickname: [
          { required: true, message: '请输入昵称', trigger: 'blur' },
          { min: 1, max: 20, message: '长度在 1 到 20 个字符', trigger: 'blur' }
        ]
      },
      passwordForm: {
        id: null,
        password: '',
        newPassword: '',
        confirmPassword: ''
      },
      passwordRules: {
        password: [
          { required: true, message: '请输入原密码', trigger: 'blur' },
          { min: 6, max: 20, message: '长度在 6 到 20 个字符', trigger: 'blur' }
        ],
        newPassword: [
          { required: true, message: '请输入新密码', trigger: 'blur' },
          { min: 6, max: 20, message: '长度在 6 到 20 个字符', trigger: 'blur' }
        ],
        confirmPassword: [
          { required: true, validator: validatePass, trigger: 'blur' }
        ]
      },
    }
  },
  created() {
    // 初始化表单数据
    if (this.adminInfo) {
      this.form = { ...this.adminInfo }
      this.passwordForm.id = this.adminInfo.id
    }
  },
  methods: {
    resolveAvatar,
    // 更新个人信息
    updateProfile() {
      this.$refs.form.validate(valid => {
        if (valid) {
          // 后端只接受昵称与头像；用户名、角色不在更新范围内
          request.put(`/admin/update/${this.form.id}`, {
            nickname: this.form.nickname,
            avatar: this.form.avatar
          }).then(res => {
            if (res.code === '0') {
              // 更新 localStorage 中的管理员信息
              const updatedInfo = { ...this.form, name: this.form.nickname || this.form.username }
              this.$emit('info-updated', updatedInfo)
            } else {
              this.$message.error(res.msg || '更新失败')
            }
          }).catch(() => {
            this.$message.error('更新个人信息失败')
          })
        } else {
          return false
        }
      })
    },
    // 修改密码
    updatePassword() {
      this.$refs.passwordForm.validate(valid => {
        if (valid) {
          request.post('/admin/password', this.passwordForm).then(res => {
            if (res.code === '0') {
              this.$message.success('密码修改成功')
              // 清空表单
              this.passwordForm.password = ''
              this.passwordForm.newPassword = ''
              this.passwordForm.confirmPassword = ''
              this.$refs.passwordForm.resetFields()
            } else {
              this.$message.error(res.msg || '密码修改失败')
            }
          }).catch(() => {
            this.$message.error('密码修改失败')
          })
        } else {
          return false
        }
      })
    },
    // 更换头像：走 axios 实例（带接口前缀与管理员令牌）；失败时把后端的原因显示出来
    uploadAvatar(options) {
      return uploadFile('/admin/avatar', options.file, 'admin').then(res => {
        if (res.code === '0' && res.data) {
          this.form.avatar = res.data
          const updatedInfo = { ...this.form, name: this.form.nickname || this.form.username }
          this.$emit('info-updated', updatedInfo)
          this.$message.success('头像上传成功')
        } else {
          this.$message.error(res.msg || '头像上传失败')
        }
      })
    },
    // 上传头像前的校验：类型与大小
    beforeAvatarUpload(file) {
      return validateImageFile(file, this.$message)
    }
  }
}
</script>

<style scoped>
.profile-management {
  padding: 20px;
}

.avatar-card {
  text-align: center;
}

.avatar-container {
  padding: 20px 0;
}

.avatar-container h3 {
  margin: 15px 0 5px;
}

.avatar-container p {
  margin: 0;
  color: #909399;
}

.avatar-uploader {
  margin-top: 15px;
}
</style>