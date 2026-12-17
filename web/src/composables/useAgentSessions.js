import { ref } from 'vue'
import { agentApi } from '../api/agent'

/** 所有会话，最近用过的在前。documentId 是它关联的文档，没有关联时为空串 */
const sessionList = ref([])
const sessionsLoading = ref(false)

async function fetchSessions() {
  sessionsLoading.value = true
  try {
    const res = await agentApi.listSessions()
    sessionList.value = (res.data || []).map(s => ({
      sessionId: s.sessionId,
      documentId: s.documentId || '',
      title: s.title || '新会话',
      updatedAt: s.updatedAt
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
