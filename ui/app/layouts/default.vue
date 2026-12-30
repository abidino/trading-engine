<script setup lang="ts">
const route = useRoute()
const router = useRouter()

const navigation = [
  { name: 'Overview', path: '/', icon: 'heroicons:chart-bar-square' },
  { name: 'Cycles', path: '/cycles', icon: 'heroicons:arrow-path' },
  { name: 'Decisions', path: '/decisions', icon: 'heroicons:scale' },
  { name: 'Trades', path: '/trades', icon: 'heroicons:arrows-right-left' },
  { name: 'Candidates', path: '/candidates', icon: 'heroicons:magnifying-glass' },
  { name: 'Journal', path: '/journal', icon: 'heroicons:book-open' },
  { name: 'Settings', path: '/settings', icon: 'heroicons:cog-6-tooth' },
]

const username = ref('')
onMounted(() => {
  username.value = localStorage.getItem('username') || useCookie('username').value || 'User'
})

const isActive = (path: string) => (path === '/' ? route.path === '/' : route.path.startsWith(path))

function logout() {
  localStorage.removeItem('auth_token')
  localStorage.removeItem('username')
  useCookie('auth_token').value = null
  useCookie('username').value = null
  router.push('/login')
}
</script>

<template>
  <div class="flex h-screen">
    <aside class="flex w-56 flex-col border-r border-gray-800 bg-gray-900">
      <div class="flex h-16 items-center gap-3 border-b border-gray-800 px-5">
        <div class="flex h-8 w-8 items-center justify-center rounded-lg bg-blue-600">
          <Icon name="heroicons:building-library" class="h-5 w-5 text-white" />
        </div>
        <div>
          <div class="text-sm font-bold text-white">AI Fund</div>
          <div class="text-[11px] text-gray-500">paper · US equities</div>
        </div>
      </div>
      <nav class="flex-1 space-y-1 px-3 py-4">
        <NuxtLink v-for="item in navigation" :key="item.path" :to="item.path"
                  :class="isActive(item.path) ? 'nav-link-active' : 'nav-link'">
          <Icon :name="item.icon" class="h-5 w-5" />
          {{ item.name }}
        </NuxtLink>
      </nav>
      <div class="flex items-center justify-between border-t border-gray-800 px-4 py-3">
        <span class="text-sm text-gray-300">{{ username }}</span>
        <button class="rounded p-1.5 text-gray-400 hover:bg-gray-800 hover:text-white" title="Logout" @click="logout">
          <Icon name="heroicons:arrow-right-on-rectangle" class="h-5 w-5" />
        </button>
      </div>
    </aside>
    <main class="flex-1 overflow-y-auto">
      <div class="mx-auto max-w-7xl p-6">
        <slot />
      </div>
    </main>
  </div>
</template>
