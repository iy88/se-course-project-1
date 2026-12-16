<script setup lang="ts">
/*
 * Management user directory (CHG-028).
 *
 * The backend applies the keyword, the ordering and the page window before returning rows, so this
 * page only renders the authorized projection. Entering one row keeps the original case as the
 * place where a restriction can be lifted.
 */
import { onMounted, onUnmounted, ref, watch } from "vue";
import UiIcon from "../../../shared/UiIcon.vue";
import type { ManagementUserRow } from "../api/users";
import { listUsers } from "../api/users";
import { AbortedError } from "../api/errors";
import { navigate } from "../app/router";
import EmptyState from "../components/EmptyState.vue";
import ErrorNotice from "../components/ErrorNotice.vue";
import LoadingBlock from "../components/LoadingBlock.vue";
import PageHeader from "../components/PageHeader.vue";
import PaginationBar from "../components/PaginationBar.vue";

const props = defineProps<{ keyword: string }>();

const items = ref<ManagementUserRow[]>([]);
const loading = ref(false);
const error = ref<unknown>(null);
const page = ref(1);
const pageSize = 20;
const total = ref(0);
const keywordDraft = ref(props.keyword);
let controller: AbortController | null = null;

async function load(target = page.value): Promise<void> {
  controller?.abort();
  const request = new AbortController();
  controller = request;
  loading.value = true;
  error.value = null;
  try {
    const result = await listUsers(
      { keyword: props.keyword, page: target, pageSize },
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
  () => props.keyword,
  () => {
    keywordDraft.value = props.keyword;
    void load(1);
  },
);

function submitSearch(): void {
  navigate({ name: "users", keyword: keywordDraft.value.trim() });
}

function clearSearch(): void {
  keywordDraft.value = "";
  if (!props.keyword) return;
  navigate({ name: "users", keyword: "" });
}

function openBanCases(item: ManagementUserRow): void {
  navigate({ name: "userBanCases", accountId: item.account_id, status: "all" });
}
</script>

<template>
  <div class="stack stack--loose">
    <PageHeader
      title="用户与封禁"
      description="按账户编号或显示名定位用户，再查看你有权处理的封禁来源。"
    >
      <template #actions>
        <span class="chip">共 {{ total }} 个账户</span>
      </template>
    </PageHeader>

    <form class="toolbar" role="search" @submit.prevent="submitSearch">
      <label class="field toolbar__search">
        <span class="visually-hidden">账户编号或显示名</span>
        <input
          v-model="keywordDraft"
          class="input"
          type="search"
          placeholder="账户编号或显示名"
          autocomplete="off"
        />
      </label>
      <button type="submit" class="btn btn--primary btn--small">
        <UiIcon name="search" />搜索
      </button>
      <button
        v-if="props.keyword"
        type="button"
        class="btn btn--ghost btn--small"
        @click="clearSearch"
      >
        清除
      </button>
    </form>

    <p class="muted">数字关键词按账户编号精确匹配，其他关键词按显示名匹配；空格会被忽略。</p>

    <section class="card" :aria-busy="loading">
      <LoadingBlock v-if="loading && !items.length" label="正在加载用户…" />
      <ErrorNotice v-else-if="error" :error="error" @retry="load()" />
      <EmptyState
        v-else-if="!items.length"
        title="没有匹配的账户"
        :description="props.keyword ? '换一个编号或显示名再试。' : '账户会显示在这里。'"
      />
      <template v-else>
        <div class="table-wrap">
          <table class="table">
            <thead>
              <tr>
                <th>账户</th>
                <th>显示名</th>
                <th>封禁状态</th>
                <th><span class="visually-hidden">操作</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in items" :key="item.account_id">
                <td class="mono">#{{ item.account_id }}</td>
                <td>{{ item.display_name }}</td>
                <td>
                  <span class="chip" :class="{ 'chip--active': item.is_banned }">
                    {{ item.is_banned ? "封禁中" : "无生效封禁" }}
                  </span>
                </td>
                <td class="users-actions">
                  <button type="button" class="btn btn--small" @click="openBanCases(item)">
                    <UiIcon name="file" />封禁来源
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
.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: var(--space-2);
}

.toolbar__search {
  flex: 1 1 16rem;
  margin: 0;
}

.users-actions {
  text-align: end;
}
</style>
