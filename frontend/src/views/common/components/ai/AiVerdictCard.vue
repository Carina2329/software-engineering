<script setup lang="ts">
import { computed } from 'vue'
import { blockingReasonLabel, formatAsOf, nextStepLabel } from './aiTypes'
import type { AiVerdict } from './aiTypes'

const props = defineProps<{
  verdict: AiVerdict
}>()

const reasons = computed(() => props.verdict.blockingReasons || [])
const steps = computed(() => reasons.value.map((reason) => nextStepLabel(reason)))
</script>

<template>
  <section
    :class="['ai-verdict-card', verdict.canRegister ? 'is-allowed' : 'is-blocked']"
    aria-live="polite"
  >
    <div class="ai-verdict-head">
      <strong>{{ verdict.headline }}</strong>
      <span class="ai-verdict-badge">后端预检</span>
    </div>

    <div v-if="!verdict.canRegister && reasons.length" class="ai-verdict-reasons">
      <span>阻断原因：</span>
      <el-tag
        v-for="reason in reasons"
        :key="reason"
        type="danger"
        effect="light"
        size="small"
      >
        {{ blockingReasonLabel(reason) }}
      </el-tag>
    </div>

    <div v-if="!verdict.canRegister && steps.length" class="ai-verdict-next">
      <span class="ai-verdict-next-title">下一步建议</span>
      <ul>
        <li v-for="(step, index) in steps" :key="index">{{ step }}</li>
      </ul>
    </div>

    <p class="ai-verdict-note">
      结论由后端 checkCanRegister 生成，AI 仅解释原因。以 {{ formatAsOf(verdict.asOf) }} 数据为准，请以届时页面为准。
    </p>
  </section>
</template>

<style scoped>
.ai-verdict-card {
  display: grid;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border);
  border-left-width: 4px;
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.ai-verdict-card.is-allowed {
  border-left-color: var(--color-success);
}

.ai-verdict-card.is-blocked {
  border-left-color: var(--color-danger);
}

.ai-verdict-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
}

.ai-verdict-head strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  line-height: var(--line-height-tight);
}

.ai-verdict-badge {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-xs);
}

.ai-verdict-reasons {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.ai-verdict-next {
  padding-top: var(--space-2);
  border-top: 1px dashed var(--color-border);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.ai-verdict-next-title {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-medium);
}

.ai-verdict-next ul {
  margin: var(--space-1) 0 0;
  padding-left: 18px;
}

.ai-verdict-next li {
  margin: 2px 0;
}

.ai-verdict-note {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}
</style>
