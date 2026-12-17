<script setup lang="ts">
import { onMounted, onUnmounted, ref } from "vue";
import { readCaseProductSnapshot, type CaseProductSnapshot } from "../api/cases";
import { formatCents, formatDateTime } from "../app/format";
import ErrorNotice from "../components/ErrorNotice.vue";
import LoadingBlock from "../components/LoadingBlock.vue";
import PageHeader from "../components/PageHeader.vue";

const props = defineProps<{ caseId: string; productId: string }>();
const snapshot = ref<CaseProductSnapshot>();
const error = ref<unknown>();
const controller = new AbortController();

async function load() {
  error.value = undefined;
  try {
    snapshot.value = await readCaseProductSnapshot(
      props.caseId,
      props.productId,
      controller.signal,
    );
  } catch (cause) {
    if (!controller.signal.aborted) error.value = cause;
  }
}

onMounted(load);
onUnmounted(() => controller.abort());
</script>

<template>
  <div class="stack stack--loose">
    <PageHeader :eyebrow="`事项 #${caseId} · 商品 #${productId}`" title="商品快照" />
    <ErrorNotice v-if="error" :error="error" @retry="load" />
    <section v-else-if="snapshot" class="card stack">
      <p class="muted">快照时间 {{ formatDateTime(snapshot.updated_at) }}</p>
      <h2>{{ snapshot.title }}</h2>
      <strong>{{ formatCents(snapshot.price_cents) }}</strong>
      <p class="pre-line">{{ snapshot.description }}</p>
    </section>
    <LoadingBlock v-else label="正在读取商品快照…" />
  </div>
</template>
