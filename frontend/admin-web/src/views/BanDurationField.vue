<script setup lang="ts">
const days = defineModel<number | "" | null>({ required: true });
const lastDay = Date.UTC(9999, 11, 31);
const maxDays = Math.floor(lastDay / 86400000) - Math.floor(Date.now() / 86400000);
</script>

<template>
  <label class="field">
    <span>封禁期限</span>
    <select
      class="select"
      :value="days === null ? 'permanent' : 'timed'"
      @change="days = ($event.target as HTMLSelectElement).value === 'timed' ? 1 : null"
    >
      <option value="permanent">永久</option>
      <option value="timed">指定天数</option>
    </select>
  </label>
  <label v-if="days !== null" class="field">
    <span>封禁天数</span>
    <input
      v-model="days"
      type="number"
      inputmode="numeric"
      class="input"
      required
      min="1"
      step="1"
      :max="maxDays"
      name="duration_days"
    />
    <span class="field__hint">从处置生效时起，每天按 24 小时计算。</span>
  </label>
</template>
