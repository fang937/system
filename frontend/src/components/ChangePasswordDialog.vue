<template>
  <el-dialog
    v-model="visible"
    title="修改密码"
    width="460px"
    :close-on-click-modal="false"
    destroy-on-close
    @closed="reset"
  >
    <div class="who">
      <span class="who-avatar">{{ (store.user?.name || '?').slice(0, 1) }}</span>
      <div>
        <div class="who-name">{{ store.user?.name || store.user?.username }}</div>
        <div class="tiny">账号 {{ store.user?.username }} · {{ store.user?.roleLabel }}</div>
      </div>
    </div>

    <el-form ref="formRef" :model="form" :rules="rules" label-width="88px" @submit.prevent>
      <el-form-item label="原密码" prop="oldPassword">
        <el-input v-model="form.oldPassword" type="password" show-password autocomplete="current-password" />
      </el-form-item>
      <el-form-item label="新密码" prop="newPassword">
        <el-input v-model="form.newPassword" type="password" show-password autocomplete="new-password" />
      </el-form-item>

      <!-- 强度条 + 规则清单：提交前就把不合格的原因写清楚，不让用户靠猜 -->
      <div class="strength">
        <div class="bars">
          <span v-for="i in 3" :key="i" class="bar" :class="barClass(i)" />
        </div>
        <span class="strength-label" :class="'lv-' + level">{{ strengthText }}</span>
      </div>
      <ul class="rules">
        <li v-for="rule in ruleList" :key="rule.key" :class="{ ok: rule.ok }">
          <el-icon v-if="rule.ok"><CircleCheckFilled /></el-icon>
          <el-icon v-else><CircleClose /></el-icon>
          <span>{{ rule.text }}</span>
        </li>
      </ul>

      <el-form-item label="确认密码" prop="confirmPassword" class="confirm-item">
        <el-input v-model="form.confirmPassword" type="password" show-password autocomplete="new-password" />
      </el-form-item>
    </el-form>

    <el-alert v-if="errorMessage" :closable="false" type="error" show-icon class="err">
      <template #title>{{ errorMessage }}</template>
    </el-alert>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!canSubmit" @click="submit">确认修改</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { CircleCheckFilled, CircleClose } from '@element-plus/icons-vue'
import { api } from '../api/index.js'
import { useUserStore } from '../stores/user.js'

const store = useUserStore()
const visible = ref(false)
const saving = ref(false)
const errorMessage = ref('')
const formRef = ref(null)

const form = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

/* ---------------- 密码强度：与后端 PasswordPolicy 同一口径 ---------------- */
const MIN_LENGTH = 8
const MAX_LENGTH = 32
const MIN_CLASSES = 3

const hasUpper = (v) => /[A-Z]/.test(v)
const hasLower = (v) => /[a-z]/.test(v)
const hasDigit = (v) => /[0-9]/.test(v)
const hasSymbol = (v) => /[!@#$%^&*()\-_=+\[\]{};:,.?/|~`]/.test(v)
const classCount = (v) => [hasUpper(v), hasLower(v), hasDigit(v), hasSymbol(v)].filter(Boolean).length

const ruleList = computed(() => {
  const v = form.newPassword || ''
  const missing = []
  if (!hasUpper(v)) missing.push('大写字母')
  if (!hasLower(v)) missing.push('小写字母')
  if (!hasDigit(v)) missing.push('数字')
  if (!hasSymbol(v)) missing.push('符号')
  return [
    {
      key: 'length',
      ok: v.length >= MIN_LENGTH && v.length <= MAX_LENGTH,
      text: `长度 ${MIN_LENGTH}~${MAX_LENGTH} 位（当前 ${v.length} 位）`
    },
    {
      key: 'classes',
      ok: classCount(v) >= MIN_CLASSES,
      text: `大写 / 小写 / 数字 / 符号至少 ${MIN_CLASSES} 类（当前 ${classCount(v)} 类${
        classCount(v) < MIN_CLASSES && missing.length ? '，还缺 ' + missing.join('、') : ''
      }）`
    },
    { key: 'space', ok: Boolean(v) && !/\s/.test(v), text: '不含空格' },
    { key: 'ascii', ok: Boolean(v) && !/[^\x21-\x7e]/.test(v), text: '仅使用英文、数字与常见符号' },
    {
      key: 'diff',
      // 原密码还没填时无法比较，先不判失败；一旦填了就必须不同（提交时后端再校验一次）
      ok: !form.oldPassword || v !== form.oldPassword,
      text: '与当前密码不同'
    },
    { key: 'account', ok: Boolean(v) && v.toLowerCase() !== String(store.user?.username || '').toLowerCase(), text: '与登录账号不同' }
  ]
})

const passed = computed(() => ruleList.value.every((r) => r.ok))
const level = computed(() => {
  if (!passed.value) return 0
  return classCount(form.newPassword) >= 4 && form.newPassword.length >= 12 ? 3 : 2
})
const strengthText = computed(() => ['弱 — 不满足要求', '弱 — 不满足要求', '中 — 可以使用', '强'][level.value])
const barClass = (i) => (i <= level.value ? `on lv-${level.value}` : '')

const canSubmit = computed(
  () => Boolean(form.oldPassword) && Boolean(form.confirmPassword) && passed.value && form.confirmPassword === form.newPassword
)

const rules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    {
      validator: (_rule, value, callback) => {
        if (!value) return callback(new Error('请输入新密码'))
        if (value === form.oldPassword) return callback(new Error('新密码不能与原密码相同'))
        if (!passed.value) {
          const first = ruleList.value.find((r) => !r.ok)
          return callback(new Error(first ? first.text : '密码强度不足'))
        }
        callback()
      },
      trigger: ['blur', 'change']
    }
  ],
  confirmPassword: [
    {
      validator: (_rule, value, callback) => {
        if (!value) return callback(new Error('请再次输入新密码'))
        if (value !== form.newPassword) return callback(new Error('两次输入的新密码不一致'))
        callback()
      },
      trigger: ['blur', 'change']
    }
  ]
}

function open() {
  reset()
  visible.value = true
}

function reset() {
  form.oldPassword = ''
  form.newPassword = ''
  form.confirmPassword = ''
  errorMessage.value = ''
  saving.value = false
  formRef.value?.clearValidate()
}

async function submit() {
  errorMessage.value = ''
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  saving.value = true
  try {
    const result = await api.changePassword({ oldPassword: form.oldPassword, newPassword: form.newPassword })
    ElMessage.success(result?.message || '密码已修改，请使用新密码重新登录')
    visible.value = false
  } catch (e) {
    // 后端有更严格的兜底校验，把它的原话展示出来，前端不再二次加工
    errorMessage.value = e?.message || '修改失败，请稍后重试'
  } finally {
    saving.value = false
  }
}

defineExpose({ open })
</script>

<style scoped>
.who {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  margin-bottom: 14px;
  background: var(--fill-2, #f6f8fa);
  border-radius: 10px;
}

.who-avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  font-weight: 600;
  color: #fff;
  background: var(--brand, #2f7d6e);
}

.who-name {
  font-weight: 600;
  font-size: 14px;
}

.strength {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: -4px 0 8px 88px;
}

.bars {
  display: flex;
  gap: 4px;
  flex: 1;
}

.bar {
  height: 5px;
  flex: 1;
  border-radius: 3px;
  background: var(--line, #e5e7eb);
}

.bar.on.lv-2 {
  background: #e6a23c;
}

.bar.on.lv-3 {
  background: #2f9e6e;
}

.strength-label {
  font-size: 12px;
  color: var(--label-3, #8a8f98);
  white-space: nowrap;
}

.strength-label.lv-2 {
  color: #b8791b;
}

.strength-label.lv-3 {
  color: #237a54;
}

.rules {
  list-style: none;
  margin: 0 0 14px 88px;
  padding: 0;
  display: grid;
  gap: 4px;
}

.rules li {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--label-3, #8a8f98);
}

.rules li.ok {
  color: #237a54;
}

.confirm-item {
  margin-top: 4px;
}

.err {
  margin-top: 4px;
}
</style>
