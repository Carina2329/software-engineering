<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import type { SearchSuggestion } from '../../types/search'

const props = withDefaults(defineProps<{
  modelValue: string
  suggestions?: SearchSuggestion[]
  loading?: boolean
  error?: string
  hint?: string
  disabled?: boolean
}>(), {
  suggestions: () => [],
  loading: false,
  error: '',
  hint: '',
  disabled: false,
})

const emit = defineEmits<{
  'update:modelValue': [value: string]
  input: [value: string]
  search: []
  select: [item: SearchSuggestion]
  retry: []
}>()

const inputRef = ref<HTMLInputElement | null>(null)
// focused/dismissed 共同控制弹层是否显示；按 Esc、点击外部或提交后 dismissed=true。
const focused = ref(false)
const dismissed = ref(false)
// 中文输入法 composition 期间不触发联想，等 compositionend 再发最终文本。
const composing = ref(false)
// 键盘上下键当前指向的候选；-1 表示没有活动项。
const activeIndex = ref(-1)
const inputId = 'contest-search-input'
const listboxId = 'contest-search-suggestions'
const hintId = 'contest-search-hint'

const hasSuggestions = computed(() => props.suggestions.length > 0)
// loading 和 error 也需要展开弹层，否则用户看不到加载或重试状态。
const expanded = computed(
  () =>
    focused.value
    && !dismissed.value
    && (props.loading || Boolean(props.error) || hasSuggestions.value),
)

watch(
  () => props.suggestions,
  () => {
    // 新候选到达后默认选择第一项，并清除之前的关闭状态。
    activeIndex.value = props.suggestions.length > 0 ? 0 : -1
    dismissed.value = false
  },
)

function optionId(index: number): string {
  return `contest-search-option-${index}`
}

function emitInput(value: string): void {
  // modelValue 始终更新；composition 期间暂不请求联想。
  emit('update:modelValue', value)
  if (!composing.value) emit('input', value)
}

function handleInput(event: Event): void {
  const target = event.target as HTMLInputElement
  dismissed.value = false
  activeIndex.value = -1
  emitInput(target.value)
}

function handleCompositionEnd(event: CompositionEvent): void {
  composing.value = false
  emit('input', (event.target as HTMLInputElement).value)
}

function handleFocus(): void {
  focused.value = true
  dismissed.value = false
}

function handleBlur(): void {
  focused.value = false
  dismissed.value = true
}

function moveActive(offset: number): void {
  if (props.suggestions.length === 0) return
  // 使用取模实现首尾循环，上下键不会越界。
  const current = activeIndex.value < 0 ? -1 : activeIndex.value
  activeIndex.value =
    (current + offset + props.suggestions.length) % props.suggestions.length
}

function selectItem(item: SearchSuggestion): void {
  dismissed.value = true
  emit('select', item)
  void nextTick(() => inputRef.value?.focus())
}

function handleEnter(): void {
  const item = props.suggestions[activeIndex.value]
  if (expanded.value && item) {
    // Enter 优先选择当前联想；没有活动候选时才执行普通搜索。
    selectItem(item)
    return
  }
  dismissed.value = true
  emit('search')
}

function handleClear(): void {
  // 清空后关闭弹层并把焦点留在输入框，方便继续打字。
  dismissed.value = true
  activeIndex.value = -1
  emitInput('')
  void nextTick(() => inputRef.value?.focus())
}
</script>

<template>
  <div class="search-suggest">
    <div class="search-input-shell" :class="{ disabled }">
      <!-- role=combobox + aria-activedescendant 让读屏软件能知道当前键盘选中项。 -->
      <input
        :id="inputId"
        ref="inputRef"
        class="search-native-input"
        :value="modelValue"
        :disabled="disabled"
        type="search"
        autocomplete="off"
        role="combobox"
        aria-autocomplete="list"
        :aria-expanded="expanded"
        :aria-controls="listboxId"
        :aria-describedby="hint ? hintId : undefined"
        :aria-activedescendant="
          activeIndex >= 0 && expanded ? optionId(activeIndex) : undefined
        "
        placeholder="输入至少 2 个字符搜索竞赛或届次"
        @input="handleInput"
        @focus="handleFocus"
        @blur="handleBlur"
        @compositionstart="composing = true"
        @compositionend="handleCompositionEnd"
        @keydown.down.prevent="moveActive(1)"
        @keydown.up.prevent="moveActive(-1)"
        @keydown.enter.prevent="handleEnter"
        @keydown.esc.prevent="dismissed = true"
      />
      <button
        v-if="modelValue && !disabled"
        class="clear-button"
        type="button"
        aria-label="清空搜索关键词"
        @click="handleClear"
      >
        ×
      </button>
    </div>

    <p v-if="hint" :id="hintId" class="search-hint" role="status">
      {{ hint }}
    </p>

    <!-- mousedown.prevent 防止点击候选前 input 先 blur，导致 click 选不中。 -->
    <div
      v-if="expanded"
      class="suggestion-popover"
      @mousedown.prevent
    >
      <p v-if="loading" class="suggestion-state" role="status">正在加载联想…</p>
      <template v-else-if="error">
        <p class="suggestion-state error" role="alert">{{ error }}</p>
        <el-button link type="primary" @click="emit('retry')">重试联想</el-button>
      </template>
      <ul v-else :id="listboxId" role="listbox" aria-label="竞赛搜索联想">
        <li
          v-for="(item, index) in suggestions"
          :id="optionId(index)"
          :key="`${item.type}-${item.business_id}`"
          role="option"
          :aria-selected="index === activeIndex"
          :class="['suggestion-item', { active: index === activeIndex }]"
          @mouseenter="activeIndex = index"
          @click="selectItem(item)"
        >
          <span class="suggestion-type">
            {{ item.type === 'CONTEST' ? '竞赛' : '届次' }}
          </span>
          <span class="suggestion-copy">
            <strong>{{ item.text }}</strong>
            <small v-if="item.type === 'EDITION'">{{ item.contest_name }}</small>
          </span>
        </li>
      </ul>
    </div>
  </div>
</template>

<style scoped>
.search-suggest {
  position: relative;
  width: 100%;
  min-width: 0;
}

.search-input-shell {
  display: flex;
  min-height: 44px;
  align-items: center;
  border: 1px solid var(--color-control-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg-surface);
}

.search-input-shell:focus-within {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.search-input-shell.disabled {
  background: var(--color-bg-subtle);
}

.search-native-input {
  width: 100%;
  min-width: 0;
  height: 42px;
  padding: 0 var(--space-3);
  border: 0;
  outline: 0;
  color: var(--color-text-primary);
  background: transparent;
  font: inherit;
}

.search-native-input::placeholder {
  color: var(--color-text-muted);
}

.search-native-input::-webkit-search-cancel-button {
  display: none;
}

.clear-button {
  width: 44px;
  min-width: 44px;
  height: 44px;
  padding: 0;
  border: 0;
  color: var(--color-text-secondary);
  background: transparent;
  font-size: var(--font-size-lg);
  cursor: pointer;
}

.clear-button:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: -3px;
}

.search-hint {
  margin: var(--space-1) 0 0;
  color: var(--color-warning-text);
  font-size: var(--font-size-xs);
}

.suggestion-popover {
  position: absolute;
  z-index: var(--z-dropdown);
  top: calc(100% + var(--space-1));
  left: 0;
  width: 100%;
  padding: var(--space-2);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
  box-shadow: var(--shadow-sm);
}

.suggestion-popover ul {
  max-height: 320px;
  margin: 0;
  padding: 0;
  overflow-y: auto;
  list-style: none;
}

.suggestion-item {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: var(--space-3);
  align-items: start;
  min-height: 44px;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

.suggestion-item.active {
  background: var(--color-primary-soft);
}

.suggestion-type {
  min-width: 40px;
  padding: 2px var(--space-2);
  color: var(--color-primary);
  background: var(--color-primary-soft);
  border-radius: var(--radius-pill);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  text-align: center;
}

.suggestion-copy {
  display: grid;
  gap: 2px;
  min-width: 0;
  color: var(--color-text-primary);
}

.suggestion-copy strong {
  overflow: hidden;
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  text-overflow: ellipsis;
}

.suggestion-copy small {
  overflow: hidden;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  text-overflow: ellipsis;
}

.suggestion-state {
  margin: 0;
  padding: var(--space-3);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.suggestion-state.error {
  color: var(--color-danger-text);
}
</style>
