import { createApp } from 'vue'
import Workspace from '../src/views/finflow/Workspace.vue'
async function request(route, data, post, role) {
  const response = await fetch('/api/finflow/' + route + (post ? '' : '?' + new URLSearchParams(data)), {
    method: post ? 'POST' : 'GET',
    headers: { 'Content-Type':'application/json','X-FinFlow-Demo':'local','X-Demo-Role':role },
    body:post ? JSON.stringify(data) : undefined
  })
  const result = await response.json()
  if (!response.ok) throw new Error(result.message)
  return result
}
createApp(Workspace, { request, demo: true }).mount('#app')
