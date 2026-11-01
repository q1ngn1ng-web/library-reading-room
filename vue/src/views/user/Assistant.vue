<template>
  <div class="assistant-page">
    <h2 class="page-title">AI 助手</h2>

    <div class="assistant-card">
      <div class="ask-row">
        <el-select v-model="floor" size="small" class="floor-select" placeholder="楼层">
          <el-option v-for="f in floorOptions" :key="f" :label="f + ' 楼'" :value="f"></el-option>
        </el-select>
        <el-input
          v-model="question"
          size="small"
          placeholder="例如：还有空座吗 / 有靠窗的位置吗 / 找个旁边没人的座位"
          @keyup.enter.native="ask"
        ></el-input>
        <el-button type="primary" size="small" :loading="loading" @click="ask">提问</el-button>
      </div>

      <div class="quick-row">
        <el-button size="mini" round @click="quick('还有空座吗')">空座</el-button>
        <el-button size="mini" round @click="quick('有靠窗的位置吗')">靠窗</el-button>
        <el-button size="mini" round @click="quick('有电源插座的位置吗')">电源位</el-button>
        <el-button size="mini" round @click="quick('有旁边没人的位置吗')">安静座</el-button>
        <el-button size="mini" round @click="quick('推荐一个旁边和对面都没有人的座位')">推荐座位</el-button>
      </div>

      <div v-loading="loading" class="answer-area">
        <div v-if="lastError" class="answer error">
          {{ lastError }}
          <div v-if="lastError.includes('预约')" style="margin-top: 8px;">
            <el-button type="primary" size="mini" @click="$router.push('/seat-reservation')">去预约</el-button>
          </div>
        </div>
        <div v-else-if="lastAnswer" class="answer">
          {{ lastAnswer }}
          <div v-if="goTarget" style="margin-top: 10px;">
            <el-button type="primary" size="mini" @click="$router.push({ path: '/seat-reservation', query: { floor: goTarget.floor, seat: goTarget.seat } })">去预约 {{ goTarget.floor }} 楼 {{ goTarget.seat }} 号</el-button>
          </div>
        </div>
        <div v-else class="answer placeholder">
          我可以帮你查各楼层的空座、靠窗位、电源位和安静座（旁边没人的位置）。
          <br />演示环境里只有 1 楼有真实座位数据，问其他楼层会得到"暂无空座"——那是真实答案，不是坏了。
        </div>
      </div>
    </div>

    <div class="tips">
      小贴士：回答基于实时座位数据；预约请到「座位预约」页操作。助手仅对在馆读者开放。
    </div>
  </div>
</template>

<script>
import { askAssistant } from '@/api/assistant'

export default {
  name: 'Assistant',
  data() {
    return {
      floor: 1,
      floorOptions: [1, 2, 3, 4, 5],
      question: '',
      lastAnswer: '',
      lastError: '',
      goTarget: null,
      loading: false
    }
  },
  methods: {
    quick(text) {
      this.question = text
      this.ask()
    },
    async ask() {
      const q = this.question.trim()
      if (!q || this.loading) return
      this.loading = true
      this.lastError = ''
      try {
        const res = await askAssistant(`${this.floor}楼${q}`)
        if (res.code === '0') {
          this.lastAnswer = res.data
          // 推荐与代约回复含"X 楼 X 号座位"时，提供去预约跳转
          const m = (res.data || '').match(/(?:推荐|已为你预约)\s*(\d+)\s*楼\s*(\d+)\s*号座位/)
          this.goTarget = m ? { floor: Number(m[1]), seat: Number(m[2]) } : null
        } else {
          this.lastError = res.msg || '助手暂时无法回答'
        }
      } catch (e) {
        // 401 登出由拦截器统一处理；其余在此兜底
        if (!this.lastError) this.lastError = '请求失败，请稍后重试'
      } finally {
        this.loading = false
      }
    }
  }
}
</script>

<style scoped>
.assistant-page {
  max-width: 760px;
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

.assistant-card {
  background: #fff;
  border-radius: var(--rr-radius);
  box-shadow: var(--rr-shadow);
  padding: 16px 20px;
}

.ask-row {
  display: flex;
  gap: 10px;
}

.floor-select {
  width: 90px;
  flex: none;
}

.quick-row {
  margin-top: 10px;
}

.quick-row .el-button + .el-button {
  margin-left: 8px;
}

.answer-area {
  margin-top: 14px;
  min-height: 90px;
}

.answer {
  background: var(--rr-primary-bg);
  border-radius: 10px;
  padding: 14px 16px;
  font-size: 14px;
  line-height: 1.7;
  color: var(--rr-text);
  white-space: pre-wrap;
  word-break: break-word;
}

.answer.error {
  background: #fdf0ef;
  color: #c45656;
}

.answer.placeholder {
  background: #f7f9f8;
  color: var(--rr-text-sub);
}

.tips {
  margin-top: 14px;
  font-size: 12px;
  color: var(--rr-text-sub);
}
</style>
