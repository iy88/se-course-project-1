-- CHG-028 public product visibility.
--
-- A product is blocked from public reads while it has an active display restriction or its seller
-- is a party (buyer or seller) to any trade with an active freeze. The view is read-only and
-- derives every fact from the existing restriction and freeze rows; no lifecycle state is changed.

CREATE VIEW public_product_block(product_id) AS
SELECT r.product_id
  FROM product_display_restriction r
 WHERE r.released_at IS NULL
UNION
SELECT p.product_id
  FROM trade_freeze f
  JOIN trade t ON t.id = f.trade_id
  JOIN product p ON p.seller_account_id = t.buyer_id
                OR p.seller_account_id = t.seller_id
 WHERE f.ended_at IS NULL;
