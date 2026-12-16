/*
 * Public seller profile (API-CHG-028).
 *
 * One request returns the seller identity, the aggregate trading summary, the account
 * restriction labels and the first page of publicly readable products. Only aggregates
 * are exposed: the payload carries no review text, author, trade or amount details.
 */
import { request } from "./http";
import type { Page, ProductSummary, SellerRef } from "./contracts";

export interface SellerStats {
  completed_sale_count: number;
  /** Ratings left by the buyer of a completed trade and not removed by governance. */
  effective_rating_count: number;
  /** Two-decimal mean; null exactly when no effective rating exists. */
  average_rating: number | null;
  latest_rating: number | null;
}

export interface SellerBan {
  is_banned: boolean;
  has_ban_history: boolean;
}

export interface SellerProfile {
  seller: SellerRef;
  stats: SellerStats;
  ban: SellerBan;
  products: Page<ProductSummary>;
  as_of: string;
}

export function getSeller(
  accountId: string,
  page: number,
  pageSize: number,
  signal?: AbortSignal,
): Promise<SellerProfile> {
  return request<SellerProfile>("GET", `/sellers/${accountId}`, {
    query: { page, page_size: pageSize },
    signal,
  });
}
