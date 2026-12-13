<script setup lang="ts">
/*
 * Public seller profile (API-CHG-028).
 *
 * Reached from a product detail or a conversation row. The header shows the seller
 * identity, aggregate trade summary and account restriction label; the grid shows the
 * products the catalogue currently exposes. Only the private-chat entry is offered:
 * the page never sends a message or creates a purchase request by itself.
 */
import { computed, ref, watch } from "vue";
import { RouterLink, useRoute } from "vue-router";
import { getSeller, type SellerProfile } from "../../api/sellers";
import type { ProductSummary } from "../../api/contracts";
import { usePagedList } from "../../app/async";
import { formatCents, formatRelative } from "../../app/format";
import { banLabel, overPageFallback, statsRows } from "../../app/seller-view";
import { session } from "../../app/session";
import AvatarBadge from "../../components/AvatarBadge.vue";
import EmptyState from "../../components/EmptyState.vue";
import ErrorNotice from "../../components/ErrorNotice.vue";
import LoadingBlock from "../../components/LoadingBlock.vue";
import PageHeader from "../../components/PageHeader.vue";
import PaginationBar from "../../components/PaginationBar.vue";
import StateBadge from "../../components/StateBadge.vue";
import StartChatButton from "../../components/interaction/StartChatButton.vue";

const route = useRoute();

const accountId = computed(() => String(route.params.accountId ?? ""));
const profile = ref<SellerProfile | null>(null);

const products = usePagedList<ProductSummary>(async (page, pageSize, signal) => {
  const loaded = await getSeller(accountId.value, page, pageSize, signal);
  profile.value = loaded;
  return loaded.products;
});

const isSelf = computed(() => accountId.value === session.accountId.value);
const ban = computed(() => (profile.value ? banLabel(profile.value.ban) : null));
const rows = computed(() => (profile.value ? statsRows(profile.value.stats) : []));

/*
 * `items` may be empty while `total` stays positive: a product can be delisted between
 * two page loads, so the last page is allowed to answer with an empty list. That state
 * is not "the seller has no products"; step back to the page that still has products and
 * keep a manual entry when even that page is empty.
 */
const overPage = computed(
  () =>
    products.state.value === "ready" &&
    products.paging.total > 0 &&
    products.items.value.length === 0,
);
const fallbackPage = computed(() =>
  overPageFallback(products.paging.page, products.paging.total, products.paging.pageSize),
);
let steppedBack = false;
watch(overPage, (value) => {
  if (!value) {
    steppedBack = false;
    return;
  }
  if (steppedBack || products.paging.page <= 1) return;
  steppedBack = true;
  void products.load(Math.max(1, products.paging.page - 1));
});

watch(
  accountId,
  (value) => {
    profile.value = null;
    products.items.value = [];
    products.paging.total = 0;
    if (!value) return;
    void products.load(1);
  },
  { immediate: true },
);
</script>

<template>
  <div class="stack stack--loose">
    <PageHeader
      :title="profile?.seller.display_name ?? '卖家主页'"
      eyebrow="卖家主页"
      :description="
        isSelf
          ? '这是你自己的公开主页，其他用户看到的内容与你这里一致。'
          : '这里汇总该卖家的公开商品与成交评价，可直接发起私聊。'
      "
    >
      <template #actions>
        <RouterLink to="/" class="btn btn--ghost">返回逛逛</RouterLink>
      </template>
    </PageHeader>

    <LoadingBlock v-if="products.isLoading.value && !profile" label="正在加载卖家主页…" />
    <ErrorNotice
      v-else-if="products.problem.value"
      :error="products.error.value"
      @retry="products.load(1)"
    />
    <template v-else>
      <section v-if="profile" class="seller-card">
        <div class="seller-card__identity">
          <AvatarBadge
            :display-name="profile.seller.display_name"
            :url="profile.seller.avatar_url"
            size="lg"
          />
          <div class="seller-card__meta">
            <div class="inline">
              <h2>{{ profile.seller.display_name }}</h2>
              <StateBadge v-if="ban" :label="ban.text" :tone="ban.tone" />
            </div>
            <p class="muted">对方只在公开范围内可见的信息。</p>
          </div>
          <StartChatButton
            v-if="!isSelf"
            :target-account-id="profile.seller.id"
            :target-name="profile.seller.display_name"
            label="发私聊"
            variant="primary"
          />
        </div>
        <dl class="seller-card__stats">
          <div v-for="row in rows" :key="row.label" class="seller-stat">
            <dt>{{ row.label }}</dt>
            <dd>{{ row.value }}</dd>
          </div>
        </dl>
      </section>

      <section class="stack">
        <div class="inline inline--between">
          <h2>公开商品</h2>
          <span class="muted">共 {{ products.paging.total }} 件</span>
        </div>
        <LoadingBlock
          v-if="products.isLoading.value && !products.items.value.length"
          label="正在加载商品…"
        />
        <EmptyState
          v-else-if="products.paging.total === 0"
          title="还没有公开商品"
          description="该卖家当前没有可浏览的商品，已下架、审核中或受限的商品不会出现在这里。"
        >
          <RouterLink to="/" class="btn btn--primary">去逛逛</RouterLink>
        </EmptyState>
        <template v-else-if="products.items.value.length">
          <ul class="seller-grid">
            <li v-for="item in products.items.value" :key="item.id" class="seller-product">
              <RouterLink
                :to="{ name: 'product-detail', params: { productId: item.id } }"
                class="seller-product__link"
              >
                <img
                  v-if="item.thumbnail?.url"
                  :src="item.thumbnail.url"
                  :alt="item.title"
                  class="seller-product__image"
                />
                <span class="seller-product__title">{{ item.title }}</span>
                <span class="seller-product__price amount">{{
                  formatCents(item.price_cents)
                }}</span>
                <span class="seller-product__meta muted">{{
                  formatRelative(item.created_at)
                }}</span>
              </RouterLink>
            </li>
          </ul>
          <PaginationBar
            :page="products.paging.page"
            :page-size="products.paging.pageSize"
            :total="products.paging.total"
            @change="products.load"
          />
        </template>
        <div v-else class="over-page">
          <p class="muted">这一页暂时没有商品，可能刚有商品下架。</p>
          <button type="button" class="btn btn--ghost" @click="products.load(fallbackPage)">
            回到第 {{ fallbackPage }} 页
          </button>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.seller-card {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-4);
  background: var(--panel);
  border: 1px solid var(--line);
  border-radius: var(--radius);
}

.seller-card__identity {
  display: flex;
  align-items: center;
  gap: var(--space-3);
}

.seller-card__meta {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.125rem;
  min-inline-size: 0;
}

.seller-card__meta h2 {
  margin: 0;
  font-size: 1.125rem;
}

.seller-card__stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(8rem, 1fr));
  gap: var(--space-2);
  margin: 0;
}

.seller-stat {
  padding: var(--space-2);
  background: var(--panel-soft);
  border-radius: var(--radius-sm);
}

.seller-stat dt {
  color: var(--ink-faint);
  font-size: 0.75rem;
}

.seller-stat dd {
  margin: 0;
  font-weight: 600;
}

.inline--between {
  justify-content: space-between;
}

.over-page {
  display: grid;
  gap: var(--space-2);
  justify-items: start;
}

.seller-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(13rem, 1fr));
  gap: var(--space-3);
  margin: 0;
  padding: 0;
  list-style: none;
}

.seller-product {
  display: flex;
  flex-direction: column;
  background: var(--panel);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  overflow: hidden;
}

.seller-product__link {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  padding: var(--space-3);
  color: var(--ink);
}

.seller-product__link:hover {
  text-decoration: none;
  color: var(--brand-ink);
}

.seller-product__image {
  inline-size: 100%;
  block-size: 9rem;
  object-fit: cover;
  border-radius: var(--radius-sm);
}

.seller-product__title {
  font-weight: 600;
}

.seller-product__price {
  color: var(--accent);
}

.seller-product__meta {
  font-size: 0.8125rem;
}
</style>
