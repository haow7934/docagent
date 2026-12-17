<template>
  <a v-if="filed" class="icp-number" href="https://beian.miit.gov.cn/" target="_blank" rel="noopener">沪ICP备2026074994号-1</a>
</template>

<script setup>
/** 登录、注册页底部的 ICP 备案号。备案的只有 docagent.com.cn，用其他域名打开时不显示 */
const filed = location.hostname.endsWith('docagent.com.cn')
</script>

<style scoped>
.icp-number {
  position: absolute;
  bottom: 16px;
  left: 50%;
  color: var(--text-muted);
  font-size: 12px;
  transform: translateX(-50%);
}

.icp-number:hover {
  color: var(--text-secondary);
}
</style>
