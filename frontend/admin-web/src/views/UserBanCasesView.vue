<script setup lang="ts">
/*
 * One user's restriction sources (CHG-028).
 *
 * Every row is a persisted account ban. The backend only returns bans whose case is claimed by the
 * calling manager, and this page only links to that original case: the case detail keeps the
 * authorization check and the explicit release action, so no other entry point can end a ban.
 */
import { onMounted, onUnmounted, ref, watch } from "vue";
import UiIcon from "../../../shared/UiIcon.vue";
import type { ManagementUserBanCaseRow, RestrictionStatus } from "../api/users";
import { listUserBanCases } from "../api/users";
import { AbortedError } from "../api/errors";
import { formatDateTime } from "../app/format";
import { restrictionStatusLabels, restrictionStatusOptions } from "../app/labels";
import { navigate } from "../app/router";
import EmptyState from "../components/EmptyState.vue";
import ErrorNotice from "../components/ErrorNotice.vue";
import LoadingBlock from "../components/LoadingBlock.vue";
import PageHeader from "../components/PageHeader.vue";
import PaginationBar from "../components/PaginationBar.vue";

const props = defineProps<{ accountId: string; status: RestrictionStatus }>();

const items = ref<ManagementUserBanCaseRow[]>([]);
const loading = ref(false);
const error = ref<unknown>(null);
const page = ref(1);
const pageSize = 20;
const total = ref(0);
let controller: AbortController | null = null;

async function load(target = page.value): Promise<void> {
  controller?.abort();
  const request = new AbortController();
  controller = request;
  loading.value = true;
  error.value = null;
  try {
    const result = await listUserBanCases(
      props.accountId,
      { status: props.status, page: target, pageSize },
      request.signal,
    );
    if (controller !== request) return;
    items.value = result.items;
    page.value = result.page;
    total.value = result.total;
  } catch (caught) {
    if (controller !== request || caught instanceof AbortedError) return;
    error.value = caught;
  } finally {
    if (controller === request) loading.value = false;
  }
}

onMounted(() => {
  void load(1);
});

onUnmounted(() => controller?.abort());

watch(
  () => props.status,
  () => {
    items.value = [];
    page.value = 1;
    total.value = 0;
    void load(1);
  },
);

function switchStatus(status: RestrictionStatus): void {
  if (props.status === status) return;
  navigate({ name: "userBanCases", accountId: props.accountId, status });
}

function openCase(item: ManagementUserBanCaseRow): void {
  navigate({ name: "case", caseId: item.case_id, ownership: "mine", kind: "all", keyword: "" });
}
</script>

<template>
  <div class="stack stack--loose">
    <PageHeader
      title="封禁来源"
      :description="`账户 #${props.accountId} 的封禁记录，点来源进入原事项详情处理。`"
    >
      <template #actions>
        <span class="chip">共 {{ total }} 条来源</span>
      </template>
    </PageHeader>

    <div class="tabs" role="tablist" aria-label="封禁状态">
      <button
        v-for="option in restrictionStatusOptions"
        :key="option"
        type="button"
        role="tab"
        class="tab"
        :class="{ 'tab--active': props.status === option }"
        :aria-selected="props.status === option"
        @click="switchStatus(option)"
      >
        {{ restrictionStatusLabels[option] }}
      </button>
    </div>

    <p class="muted">只列出你已认领事项产生的封禁来源；解除仍需在原事项详情提交。</p>

    <section class="card" :aria-busy="loading">
      <LoadingBlock v-if="loading && !items.length" label="正在加载封禁来源…" />
      <ErrorNotice v-else-if="error" :error="error" @retry="load()" />
      <EmptyState
        v-else-if="!items.length"
        title="没有可查看的封禁来源"
        description="该账户没有你已认领事项产生的封禁记录，或当前筛选下没有记录。"
      />
      <template v-else>
        <div class="table-wrap">
          <table class="table">
            <thead>
              <tr>
                <th>来源事项</th>
                <th>状态</th>
                <th>封禁时间</th>
                <th>解除时间</th>
                <th><span class="visually-hidden">操作</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in items" :key="item.ban_id">
                <td class="mono">#{{ item.case_id }}</td>
                <td>
                  <span class="chip" :class="{ 'chip--active': item.status === 'active' }">
                    {{ item.status === "active" ? "封禁中" : "已解除" }}
                  </span>
                </td>
                <td>{{ formatDateTime(item.applied_at) }}</td>
                <td>{{ formatDateTime(item.released_at) }}</td>
                <td class="ban-cases-actions">
                  <button type="button" class="btn btn--small" @click="openCase(item)">
                    <UiIcon name="check" />查看事项
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <PaginationBar :page="page" :page-size="pageSize" :total="total" @change="load" />
      </template>
    </section>
  </div>
</template>

<style scoped>
.ban-cases-actions {
  text-align: end;
}
</style>
