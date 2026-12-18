<template><Workspace :request="api" /></template>
<script setup>
import request from '@/utils/request'
import Workspace from './Workspace.vue'
defineOptions({ name: 'FinFlow' })
function api(route, data, post) {
  const url = 'api/finflow/' + route
  return request(post ? { url, method: 'post', data } : { url, method: 'get', params: data })
}
</script>
