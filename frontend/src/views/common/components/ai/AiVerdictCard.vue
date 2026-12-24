<script setup lang="ts">
/**
 * AI 回答中的平台核验结论卡片。
 *
 * 展示报名资格结论（headline）与核验标识：可报名时仅展示结论与说明；
 * 不可报名时展示阻断原因标签和对应下一步建议。阻断原因与建议均通过编码映射为
 * 中文文案，未知编码有兜底文案；时间统一按 Asia/Shanghai 展示。
 */
import { computed } from 'vue'
import { blockingReasonLabel, formatAsOf, nextStepLabel } from './aiTypes'
import type { AiVerdict } from './aiTypes'

/** verdict 为平台核验结论；can_register 决定卡片配色与是否展示阻断信息。 */
const props = defineProps<{
  verdict: AiVerdict
}>()

// 阻断原因编码列表；后端未返回时按空数组处理。
const reasons = computed(() => props.verdict.blocking_reasons || [])
// 与阻断原因一一对应的下一步建议文案，未知编码回退为通用建议。
const steps = computed(() => reasons.value.map((reason) => nextStepLabel(reason)))
</script>

<template>
  <!-- 根据核验结论切换允许/阻断样式；aria-live 便于读屏感知结论更新 -->
  <section
    :class="['ai-verdict-card', verdict.can_register ? 'is-allowed' : 'is-blocked']"
    aria-live="polite"
  >
    <!-- 结论头部：展示平台给出的结论标题与“平台核验”标识 -->
    <div class="ai-verdict-head">
      <strong>{{ verdict.headline }}</strong>
      <span class="ai-verdict-badge">系统核验</span>
    </div>

    <!-- 仅不可报名且存在阻断原因时展示原因标签 -->
    <div v-if="!verdict.can_register && reasons.length" class="ai-verdict-reasons">
      <span>未满足条件：</span>
      <!-- 每个阻断原因编码渲染为一枚危险色标签，经 blockingReasonLabel 转成中文 -->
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

    <!-- 仅不可报名时展示下一步建议列表 -->
    <div v-if="!verdict.can_register && steps.length" class="ai-verdict-next">
      <span class="ai-verdict-next-title">下一步建议</span>
      <ul>
        <!-- 按阻断原因顺序列出对应的下一步建议文案 -->
        <li v-for="(step, index) in steps" :key="index">{{ step }}</li>
      </ul>
    </div>

    <!-- 免责说明：结论由平台核验生成，标注数据截止时间 -->
    <p class="ai-verdict-note">
      结论根据平台当前信息生成，规则助手只负责解释。信息截至 {{ formatAsOf(verdict.as_of) }}，最终以页面为准。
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
