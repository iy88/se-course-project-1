/*
 * Seller profile copy and aggregate formatting.
 *
 * The labels follow one order — banned now, banned before, never banned — and a
 * completed sale without a review still counts as a sale while both rating values
 * stay empty.
 */
import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  banLabel,
  formatAverageRating,
  formatLatestRating,
  lastPageFor,
  overPageFallback,
  statsRows,
} from "./seller-view";

describe("seller restriction label", () => {
  it("prefers the effective ban over the history flag", () => {
    assert.deepEqual(banLabel({ is_banned: true, has_ban_history: true }), {
      text: "封禁中",
      tone: "danger",
    });
  });

  it("labels a released ban as history", () => {
    assert.deepEqual(banLabel({ is_banned: false, has_ban_history: true }), {
      text: "曾被封禁",
      tone: "warn",
    });
  });

  it("keeps a neutral label when the account was never banned", () => {
    assert.deepEqual(banLabel({ is_banned: false, has_ban_history: false }), {
      text: "无正在或历史封禁",
      tone: "neutral",
    });
  });
});

describe("seller rating formatting", () => {
  it("renders the two-decimal mean from the server", () => {
    assert.equal(formatAverageRating(4.5), "4.50");
    assert.equal(formatAverageRating(4.33), "4.33");
  });

  it("keeps an empty placeholder when no effective rating exists", () => {
    assert.equal(formatAverageRating(null), "暂无");
    assert.equal(formatLatestRating(null), "暂无");
  });

  it("renders the latest rating with its unit", () => {
    assert.equal(formatLatestRating(5), "5 分");
  });
});

describe("seller summary rows", () => {
  it("counts a completed sale that has no review", () => {
    const rows = statsRows({
      completed_sale_count: 3,
      effective_rating_count: 0,
      average_rating: null,
      latest_rating: null,
    });

    assert.deepEqual(rows, [
      { label: "已完成成交", value: "3 笔" },
      { label: "有效评价", value: "0 条" },
      { label: "平均评分", value: "暂无" },
      { label: "最近评分", value: "暂无" },
    ]);
  });
});

describe("seller product pagination", () => {
  it("derives the last page from the server counts", () => {
    assert.equal(lastPageFor(21, 20), 2);
    assert.equal(lastPageFor(3, 2), 2);
    assert.equal(lastPageFor(0, 20), 1);
    assert.equal(lastPageFor(20, 20), 1);
  });

  it("steps back one page when the current page is empty", () => {
    assert.equal(overPageFallback(2, 3, 2), 1);
    assert.equal(overPageFallback(5, 21, 20), 2);
    assert.equal(overPageFallback(1, 21, 20), 1);
  });
});
