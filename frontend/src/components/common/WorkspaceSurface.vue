<script setup lang="ts">
withDefaults(defineProps<{
  padded?: boolean
  ariaLabel?: string
}>(), {
  padded: false,
  ariaLabel: '',
})
</script>

<template>
  <section
    class="workspace-surface"
    :class="{ 'is-padded': padded }"
    :aria-label="ariaLabel || undefined"
  >
    <slot />
  </section>
</template>

<style scoped>
.workspace-surface {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 6px 20px rgb(23 53 46 / 0.04);
}

.workspace-surface.is-padded {
  padding: var(--space-5);
}

@media (max-width: 760px) {
  .workspace-surface.is-padded {
    padding: var(--space-4);
  }
}
</style>
