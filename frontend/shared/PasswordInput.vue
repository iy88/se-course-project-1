<script setup lang="ts">
import { ref } from "vue";
import UiIcon from "./UiIcon.vue";

defineOptions({ inheritAttrs: false });

defineProps<{ id: string; visibilityLabel: string }>();
const password = defineModel<string>({ required: true });
const visible = ref(false);
</script>

<template>
  <div class="password-input">
    <input
      v-bind="$attrs"
      :id="id"
      v-model="password"
      class="input"
      :type="visible ? 'text' : 'password'"
    />
    <button
      type="button"
      class="password-input__toggle"
      :aria-label="visibilityLabel"
      :aria-controls="id"
      :aria-pressed="visible"
      @click="visible = !visible"
    >
      <UiIcon :name="visible ? 'eye-off' : 'eye'" />
    </button>
  </div>
</template>

<style scoped>
.password-input {
  position: relative;
  min-inline-size: 0;
}

.password-input .input {
  inline-size: 100%;
  padding-inline-end: 3rem;
}

.password-input .input::-ms-reveal {
  display: none;
}

.password-input__toggle {
  position: absolute;
  inset-block: 1px;
  inset-inline-end: 1px;
  inline-size: 2.75rem;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: inherit;
  background: transparent;
  color: inherit;
  cursor: pointer;
}

.password-input__toggle:focus-visible {
  outline: 2px solid currentColor;
  outline-offset: -4px;
}
</style>
