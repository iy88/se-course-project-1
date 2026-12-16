package io.github.iy88.project1.api.management;

import io.github.iy88.project1.api.PageSettings;
import io.github.iy88.project1.api.account.CurrentAccount;
import io.github.iy88.project1.core.BusinessError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Management account entry (CHG-028): the user directory and one user's own restriction sources.
 *
 * <p>Both routes are read-only, never cacheable and reuse the current session. They only locate the
 * original case; lifting a restriction still runs through the existing case enforcement endpoint.
 */
@RestController
@RequestMapping("/api/v1/management")
@Profile("infrastructure & !dependency-probe & !file-probe")
class ManagementDirectoryController {
    private final CurrentAccount current;
    private final ManagementDirectoryQueries queries;
    private final PageSettings pages;

    ManagementDirectoryController(CurrentAccount current, ManagementDirectoryQueries queries, PageSettings pages) {
        this.current = current;
        this.queries = queries;
        this.pages = pages;
    }

    @GetMapping("/users")
    ResponseEntity<ManagementDirectoryQueries.UserPage> users(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "page", required = false) Integer page,
            @RequestParam(name = "page_size", required = false) Integer pageSize,
            HttpServletRequest request) {
        var identity = current.require(request);
        var window = window(page, pageSize);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(queries.users(identity.account().id(), keyword, window.page(), window.pageSize()));
    }

    @GetMapping("/users/{account_id}/ban-cases")
    ResponseEntity<ManagementDirectoryQueries.BanCasePage> banCases(
            @PathVariable("account_id") String accountId,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "page", required = false) Integer page,
            @RequestParam(name = "page_size", required = false) Integer pageSize,
            HttpServletRequest request) {
        var identity = current.require(request);
        var window = window(page, pageSize);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(queries.banCases(identity.account().id(), accountId(accountId), status,
                        window.page(), window.pageSize()));
    }

    /**
     * Path identifiers are positive decimals within the backend identifier range; anything else is
     * an invalid parameter rather than an unknown account.
     */
    static long accountId(String value) {
        if (value != null && !value.isEmpty() && value.charAt(0) != '0') {
            boolean decimal = true;
            for (int index = 0; index < value.length(); index++) {
                char character = value.charAt(index);
                if (character < '0' || character > '9') {
                    decimal = false;
                    break;
                }
            }
            if (decimal) {
                try {
                    return Long.parseLong(value);
                } catch (NumberFormatException overflow) {
                    // Report the range failure with the other invalid identifier shapes.
                }
            }
        }
        throw new BusinessError("INPUT_INVALID", 422, "account_id 无效");
    }

    private PageWindow window(Integer page, Integer pageSize) {
        int resolvedPage = page == null ? 1 : page;
        int resolvedSize = pageSize == null ? pages.pageSizeDefault() : pageSize;
        if (resolvedPage <= 0 || resolvedSize <= 0 || resolvedSize > pages.pageSizeMax()) {
            throw new BusinessError("INPUT_INVALID", 422, "分页参数无效");
        }
        return new PageWindow(resolvedPage, resolvedSize);
    }

    private record PageWindow(int page, int pageSize) {
    }
}
