<script setup>
import { computed, ref, watch } from 'vue'
import { recommendTourismResources } from '@/lib/travelApi'

const props = defineProps({
  city: { type: String, default: '' },
  resources: { type: Array, default: () => [] },
})

const sceneOptions = [
  { value: 'culture', label: '文化深度' },
  { value: 'slow', label: '轻松慢游' },
  { value: 'family', label: '亲子友好' },
]

const scene = ref('culture')
const items = ref([])
const engine = ref('')
const loading = ref(false)
const errorMessage = ref('')
let requestSequence = 0

const resourceById = computed(() => {
  const map = new Map()
  for (const resource of props.resources) map.set(resource.id, resource)
  return map
})

const sceneProfile = computed(() => sceneOptions.find((item) => item.value === scene.value)?.label ?? '文化深度')

const engineLabel = computed(() => {
  if (!engine.value) return ''
  if (engine.value === 'openclaw') return 'AI 排序'
  if (engine.value === 'local-fallback') return 'AI 排序 · 本地兜底'
  return '本地排序'
})

async function load() {
  const candidates = props.resources.slice(0, 10).map((resource) => resource.id).filter(Boolean)
  if (!props.city || candidates.length < 2) {
    items.value = []
    return
  }
  const sequence = ++requestSequence
  loading.value = true
  errorMessage.value = ''
  try {
    const response = await recommendTourismResources({
      city: props.city,
      profile: scene.value,
      travelers: scene.value === 'family' ? '亲子出行' : '朋友结伴',
      pace: scene.value === 'slow' ? '舒缓慢游' : '轻松一些',
      budget: 3000,
      candidateResourceIds: candidates,
    })
    if (sequence !== requestSequence) return
    items.value = response.recommendations ?? []
    engine.value = response.engine ?? ''
  } catch (error) {
    if (sequence !== requestSequence) return
    items.value = []
    errorMessage.value = error.message || '推荐暂时不可用。'
  } finally {
    if (sequence === requestSequence) loading.value = false
  }
}

watch(() => [props.city, scene.value, props.resources.map((resource) => resource.id).join(',')], load, { immediate: true })

function placeOf(item) {
  return resourceById.value.get(item.resourceId) || {}
}
</script>

<template>
  <section class="preference-recommendation" aria-label="按你的偏好推荐">
    <header>
      <div>
        <span>PICKED FOR YOU</span>
        <h3>按你的偏好挑的地方</h3>
        <p>结合你保存过的行程与兴趣标签排序，安排过的地方会单独提示。</p>
      </div>
      <div class="scene-switch" role="group" aria-label="推荐场景">
        <button
          v-for="option in sceneOptions"
          :key="option.value"
          type="button"
          :class="{ active: scene === option.value }"
          :aria-pressed="scene === option.value"
          @click="scene = option.value"
        >{{ option.label }}</button>
      </div>
    </header>

    <p v-if="loading" class="rec-state">正在按“{{ sceneProfile }}”重新排序…</p>
    <p v-else-if="errorMessage" class="rec-state error">{{ errorMessage }}</p>
    <p v-else-if="!items.length" class="rec-state">当前城市还没有可参与推荐的已审核资源。</p>

    <ol v-else class="rec-list">
      <li v-for="(item, index) in items" :key="item.resourceId">
        <span class="rec-rank">{{ String(index + 1).padStart(2, '0') }}</span>
        <div class="rec-body">
          <div class="rec-title">
            <b>{{ placeOf(item).name || '已审核资源' }}</b>
            <em>{{ item.matchScore }} 分</em>
          </div>
          <p class="rec-reason">{{ item.reason }}</p>
          <p v-if="item.caution" class="rec-caution">{{ item.caution }}</p>
        </div>
      </li>
    </ol>

    <footer v-if="items.length && engineLabel" class="rec-foot">
      <span>{{ engineLabel }}</span>
      <button type="button" @click="load">重新排序</button>
    </footer>
  </section>
</template>

<style scoped>
.preference-recommendation { margin: 0 0 40px; padding: 26px 28px 20px; border-top: 3px solid #315b5a; background: rgba(250, 246, 237, .82); box-shadow: 0 12px 32px rgba(62, 60, 50, .06); }
.preference-recommendation header { display: flex; flex-wrap: wrap; gap: 16px; align-items: flex-end; justify-content: space-between; margin-bottom: 18px; }
.preference-recommendation header span { display: block; color: #9a5b45; font-size: 11px; letter-spacing: .22em; }
.preference-recommendation header h3 { margin: 6px 0 4px; font-family: "Noto Serif SC", "Songti SC", serif; font-size: 26px; color: #26352f; }
.preference-recommendation header p { margin: 0; color: #6b6a5e; font-size: 12px; }
.scene-switch { display: flex; border: 1px solid rgba(49, 91, 90, .28); border-radius: 999px; overflow: hidden; }
.scene-switch button { padding: 7px 14px; border: 0; background: transparent; color: #4d5a53; font-size: 12px; cursor: pointer; }
.scene-switch button.active { background: #315b5a; color: #f7f3e9; }
.rec-state { margin: 0; padding: 14px 0; color: #6b6a5e; font-size: 12px; }
.rec-state.error { color: #9a3d32; }
.rec-list { display: grid; gap: 2px; margin: 0; padding: 0; list-style: none; }
.rec-list li { display: grid; grid-template-columns: 44px 1fr; gap: 14px; padding: 14px 0; border-top: 1px dashed rgba(49, 91, 90, .18); }
.rec-list li:first-child { border-top: 0; }
.rec-rank { padding-top: 4px; color: #9a5b45; font-size: 13px; letter-spacing: .08em; }
.rec-title { display: flex; gap: 10px; align-items: baseline; }
.rec-title b { font-family: "Noto Serif SC", "Songti SC", serif; font-size: 17px; color: #26352f; }
.rec-title em { font-style: normal; color: #315b5a; font-size: 12px; }
.rec-reason { margin: 4px 0 0; color: #5d5c52; font-size: 12px; }
.rec-caution { margin: 4px 0 0; color: #9a5b45; font-size: 11px; }
.rec-foot { display: flex; align-items: center; justify-content: space-between; margin-top: 12px; padding-top: 10px; border-top: 1px solid rgba(49, 91, 90, .15); color: #8a8a7c; font-size: 11px; }
.rec-foot button { border: 0; background: transparent; color: #315b5a; font-size: 11px; cursor: pointer; text-decoration: underline; }
</style>
