package io.github.iy88.project1.api.seller;

import io.github.iy88.project1.api.account.CurrentAccount;
import io.github.iy88.project1.core.BusinessError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public seller profile reached from a product detail or a conversation row. */
@RestController
@RequestMapping("/api/v1/sellers")
@Profile("infrastructure")
class SellerController {
    private final SellerQueries sellers;
    private final CurrentAccount current;

    SellerController(SellerQueries sellers, CurrentAccount current) {
        this.sellers = sellers;
        this.current = current;
    }

    @GetMapping("/{accountId}")
    ResponseEntity<SellerQueries.SellerView> seller(@PathVariable String accountId,
                                                    @RequestParam(required = false) Integer page,
                                                    @RequestParam(value = "page_size", required = false) Integer pageSize,
                                                    HttpServletRequest request) {
        // Every signed-in account may read the catalogue identity; the viewer adds no filter here.
        current.require(request);
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(sellers.view(id(accountId), page, pageSize));
        } catch (TransientDataAccessException | DataAccessResourceFailureException
                 | CannotCreateTransactionException | TransactionTimedOutException unavailable) {
            throw new BusinessError("QUERY_DEPENDENCY_UNAVAILABLE", 503, "卖家主页暂时不可用");
        }
    }

    /** Identifiers are positive decimal strings; anything else is invalid input. */
    private static long id(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0 && Long.toString(id).equals(value)) {
                return id;
            }
        } catch (NumberFormatException invalid) {
            // Malformed and out-of-range IDs share the same response.
        }
        throw new BusinessError("INPUT_INVALID", 422, "账户标识无效");
    }
}
