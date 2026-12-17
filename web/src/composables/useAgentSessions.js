import { ref } from 'vue'
import { agentApi } from '../api/agent'

const sessionList = ref([])
const sessionsLoading = ref(false)

async function fetchSessions() {
  sessionsLoading.value = true
  try {
    const res = await agentApi.listSessions()
    sessionList.value = (res.data || []).map(s => ({
      sessionId: s.sessionId,
      title: s.title || '新对话',
      updatedAt: s.updatedAt,
      documentId: s.documentId || ''
    }))
  } catch (e) {
    console.error('Could not load chats', e)
  } finally {
    sessionsLoading.value = false
  }
}

export function useAgentSessions() {
  return { sessionList, sessionsLoading, fetchSessions }
}
