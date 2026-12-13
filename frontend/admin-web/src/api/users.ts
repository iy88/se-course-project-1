/*
 * Management account directory (CHG-028).
 *
 * The two reads only locate an account and the cases behind its restriction sources. Lifting a
 * restriction still runs through the original case detail, so this module never offers a write.
 */
import type { components } from "../../../shared/api-types";
import { request } from "./http";

export type ManagementUserRow = components["schemas"]["ManagementUserRow"];
export type ManagementUserPage = components["schemas"]["ManagementUserPage"];
export type ManagementUserBanCaseRow = components["schemas"]["ManagementUserBanCaseRow"];
export type ManagementUserBanCasePage = components["schemas"]["ManagementUserBanCasePage"];

/** `all` keeps both states; `active` and `released` follow the recorded release fact. */
export type RestrictionStatus = "all" | "active" | "released";

export interface UsersQuery {
  keyword?: string;
  page: number;
  pageSize: number;
}

/** The server trims the keyword and matches an identifier or a literal display-name substring. */
export function listUsers(query: UsersQuery, signal?: AbortSignal): Promise<ManagementUserPage> {
  return request<ManagementUserPage>("GET", "/management/users", {
    query: {
      keyword: query.keyword?.trim() || undefined,
      page: query.page,
      page_size: query.pageSize,
    },
    signal,
  });
}

export interface BanCaseQuery {
  status: RestrictionStatus;
  page: number;
  pageSize: number;
}

export function listUserBanCases(
  accountId: string,
  query: BanCaseQuery,
  signal?: AbortSignal,
): Promise<ManagementUserBanCasePage> {
  return request<ManagementUserBanCasePage>(
    "GET",
    `/management/users/${encodeURIComponent(accountId)}/ban-cases`,
    {
      query: { status: query.status, page: query.page, page_size: query.pageSize },
      signal,
    },
  );
}
