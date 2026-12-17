<template>
  <router-view />

  <GlobalAiAssistant v-if="showAiAssistant" />
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import GlobalAiAssistant from './views/components/GlobalAiAssistant.vue'
import { isLoggedIn } from './utils/session'

const route = useRoute()

// 对话页自己就是对话入口，不再挂抽屉：两处共享同一段对话，叠在一起只会让人分不清在跟谁说话
const showAiAssistant = computed(() => isLoggedIn.value && !route.path.startsWith('/dashboard'))
</script>

<style>
</style>
