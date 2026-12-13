<template>
  <div class="gi_page workplace">
    <header class="workspace-header">
      <div>
        <h1>工程实训工作台</h1>
        <p>{{ userStore.nickname }} · 个人资料空间</p>
      </div>
      <a-space wrap>
        <a-button v-if="dashboardOpen" @click="dashboardOpen = false">返回工作台</a-button>
        <a-button v-else type="primary" @click="dashboardOpen = true">实时看板</a-button>
        <a-button @click="router.push('/user/profile')">个人中心</a-button>
      </a-space>
    </header>
    <WorkspaceKnowledge v-show="!dashboardOpen" :key="userStore.userInfo.id" :active="!dashboardOpen" />
    <Suspense v-if="dashboardOpen">
      <TrainingDashboard :key="userStore.userInfo.id" />
      <template #fallback><a-spin tip="正在加载看板" /></template>
    </Suspense>
  </div>
</template>

<script setup lang="ts">
import WorkspaceKnowledge from './components/WorkspaceKnowledge.vue'
import { useUserStore } from '@/stores'

defineOptions({ name: 'Workplace' })
const userStore = useUserStore()
const router = useRouter()
const dashboardOpen = ref(false)
const TrainingDashboard = defineAsyncComponent(() => import('./components/TrainingDashboard.vue'))
</script>

<style scoped lang="scss">
.workplace {
  color: var(--color-text-1);
}

.workspace-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding: 22px 24px;
  margin-bottom: 16px;
  background: var(--color-bg-2);
  border-left: 4px solid rgb(var(--primary-6));
  border-radius: 4px;

  h1 { margin: 0; font-size: 22px; }
  p { margin: 6px 0 0; color: var(--color-text-3); }
}
</style>
