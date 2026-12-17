<template>
  <div class="auth-page">
    <el-card class="auth-card" shadow="hover">
      <div class="auth-logo">◈ DocAgent</div>
      <h2 class="auth-title">创建账号</h2>

      <el-form :model="form" :rules="rules" ref="formRef" label-position="top">

        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="请输入用户名" size="large" />
        </el-form-item>

        <el-form-item label="密码" prop="password">
          <el-input
              v-model="form.password"
              type="password"
              show-password
              placeholder="包含大小写字母、数字和符号"
              size="large"
          />

          <!-- 边输边看还差哪几条 -->
          <div class="password-checklist">
            <div v-for="check in checks" :key="check.label" :class="['check-item', { met: check.met }]">
              <el-icon><CircleCheck v-if="check.met" /><CircleClose v-else /></el-icon>
              {{ check.label }}
            </div>
          </div>
        </el-form-item>

        <el-button
            type="primary"
            class="auth-submit"
            size="large"
            @click="handleRegister"
            :loading="loading"
            :disabled="!isPasswordValid"
        >
          注册
        </el-button>

        <div class="auth-footer">
          <router-link to="/login">已有账号？去登录</router-link>
        </div>
      </el-form>
    </el-card>
    <IcpNumber />
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { useRouter } from 'vue-router'
import { userApi } from '../../api/user'
import { docApi } from '../../api/document'
import { saveSession } from '../../utils/session'
import IcpNumber from './IcpNumber.vue'

const router = useRouter()
const formRef = ref(null)
const loading = ref(false)

const form = ref({ username: '', password: '' })

const checks = computed(() => {
  const password = form.value.password
  return [
    { label: '至少 8 个字符', met: password.length >= 8 },
    { label: '包含大写字母', met: /[A-Z]/.test(password) },
    { label: '包含小写字母', met: /[a-z]/.test(password) },
    { label: '包含数字和符号（@$!%*?&）', met: /\d/.test(password) && /[@$!%*?&]/.test(password) }
  ]
})

const isPasswordValid = computed(() => checks.value.every(check => check.met))

// 密码由上面的清单和注册按钮的禁用态把关
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }]
}

const handleRegister = () => {
  formRef.value.validate(async (valid) => {
    if (!valid) return
    loading.value = true
    try {
      await userApi.register(form.value)
      // 注册完直接登录，进去先弹欢迎窗，引到注册时建好的使用手册：新账号只有这一篇
      const res = await userApi.login(form.value)
      saveSession(res.data)
      const docs = (await docApi.getUserDocs(res.data.user.id)).data
      router.push({ path: '/dashboard', query: docs.length ? { welcome: docs[0].id } : {} })
    } finally {
      loading.value = false
    }
  })
}
</script>

<style scoped>
.password-checklist {
  margin-top: 12px;
  background: var(--bg-sunken);
  padding: 12px;
  border-radius: 8px;
}
.check-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--text-muted);
  margin-bottom: 4px;
  transition: all 0.3s;
}
.check-item.met {
  color: var(--success);
  font-weight: 500;
}
.check-item .el-icon { font-size: 14px; }
</style>
