/*
 * Presentation helpers for the public seller profile.
 *
 * Kept free of Vue and HTTP so the wording is unit tested once and reused by the page.
 */
import type { SellerBan, SellerStats } from "../api/sellers";
import type { Tone } from "./labels";

export interface BanLabel {
  text: string;
  tone: Tone;
}

/**
 * Restriction labels follow one order: banned now, banned before, never banned.
 * Trade freezes are not account bans and never reach this decision.
 */
export function banLabel(ban: SellerBan): BanLabel {
  if (ban.is_banned) return { text: "封禁中", tone: "danger" };
  if (ban.has_ban_history) return { text: "曾被封禁", tone: "warn" };
  return { text: "无正在或历史封禁", tone: "neutral" };
}

/** Two-decimal mean rendered as-is; a missing rating keeps the empty placeholder. */
export function formatAverageRating(value: number | null): string {
  return value === null ? "暂无" : value.toFixed(2);
}

export function formatLatestRating(value: number | null): string {
  return value === null ? "暂无" : `${value} 分`;
}

/** Summary rows shown under the seller name; a sale without a review still counts. */
export function statsRows(stats: SellerStats): { label: string; value: string }[] {
  return [
    { label: "已完成成交", value: `${stats.completed_sale_count} 笔` },
    { label: "有效评价", value: `${stats.effective_rating_count} 条` },
    { label: "平均评分", value: formatAverageRating(stats.average_rating) },
    { label: "最近评分", value: formatLatestRating(stats.latest_rating) },
  ];
}

/** One-based last page implied by the counts the server returned. */
export function lastPageFor(total: number, pageSize: number): number {
  if (pageSize <= 0) return 1;
  return Math.max(1, Math.ceil(total / pageSize));
}

/**
 * Page to offer when the current page came back empty but `total` is still positive,
 * e.g. a product was delisted between two page loads. Steps one page back, never past
 * the last page the counts imply.
 */
export function overPageFallback(page: number, total: number, pageSize: number): number {
  return Math.max(1, Math.min(page - 1, lastPageFor(total, pageSize)));
}
