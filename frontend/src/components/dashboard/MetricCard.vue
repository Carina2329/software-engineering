<script setup lang="ts">
/**
 * 核心指标卡片（纯展示组件）。
 *
 * 展示指标名称、主数值和可选说明，并通过 `tone` 切换数值配色。
 * 组件不对 `value` 做格式化：父页面在无快照时传入占位符 `—`，有数据时传入数字。
 */
withDefaults(
  defineProps<{
    /** 指标名称，如“有效学校数”。 */
    label: string
    /** 指标主数值；无数据时由父组件传入占位字符串 `—`。 */
    value: number | string
    /** 指标说明文案，空字符串时不渲染该行。 */
    hint?: string
    /** 数值配色主题，默认绿色。 */
    tone?: 'green' | 'gold' | 'blue' | 'red'
  }>(),
  {
    // 未传 hint 时默认为空字符串，模板据此隐藏说明行。
    hint: '',
    // 未传 tone 时默认使用绿色数值主题。
    tone: 'green',
  },
)
</script>

<template>
  <!-- 根节点按 tone 拼接配色类名，决定主数值颜色 -->
  <article class="metric-card" :class="`tone-${tone}`">
    <!-- 指标名称 -->
    <div class="metric-label">{{ label }}</div>
    <!-- 指标主数值：无数据时由父组件传入占位符 `—` -->
    <div class="metric-value">{{ value }}</div>
    <!-- hint 为空字符串时隐藏说明行，保持卡片紧凑 -->
    <div v-if="hint" class="metric-hint">{{ hint }}</div>
  </article>
</template>

<style scoped>
.metric-card {
  position: relative;
  min-width: 0;
  padding: clamp(16px, 1.2vw, 24px);
  overflow: hidden;
  border: 1px solid rgba(223, 195, 122, 0.2);
  border-radius: 18px;
  background: linear-gradient(145deg, rgba(25, 57, 49, 0.86), rgba(13, 35, 31, 0.9));
  box-shadow: 0 18px 45px rgba(0, 0, 0, 0.16);
}

.metric-card::after {
  position: absolute;
  right: -22px;
  bottom: -28px;
  width: 110px;
  height: 110px;
  border: 1px solid rgba(223, 195, 122, 0.12);
  border-radius: 50%;
  content: '';
}

.metric-label {
  color: #b7c5c0;
  font-size: clamp(12px, 0.9vw, 16px);
}

.metric-value {
  margin-top: 10px;
  color: #f7f2e7;
  font-family: Georgia, 'Times New Roman', serif;
  font-size: clamp(30px, 2.6vw, 52px);
  line-height: 1;
}

.metric-hint {
  margin-top: 10px;
  color: #899b94;
  font-size: 12px;
}

.tone-gold .metric-value {
  color: #dfc37a;
}

.tone-blue .metric-value {
  color: #9bc8dd;
}

.tone-red .metric-value {
  color: #edb4a6;
}

@media (max-height: 820px) {
  .metric-card {
    padding: 14px 16px;
    border-radius: 14px;
  }

  .metric-value {
    margin-top: 6px;
    font-size: clamp(26px, 2.2vw, 40px);
  }

  .metric-hint {
    margin-top: 6px;
  }
}

@media (max-height: 720px) {
  .metric-card {
    padding: 12px 14px;
  }

  .metric-value {
    font-size: clamp(24px, 2vw, 34px);
  }
}
</style>
